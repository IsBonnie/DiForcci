package com.isadiforcci.remessa.service;

import com.isadiforcci.remessa.dto.ResolverDivergenciaUnidadeDTO;
import com.isadiforcci.remessa.dto.SalvarItemRemessaDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serviço responsável por armazenar temporariamente no servidor a cópia imutável
 * dos dados fiscais extraídos do PDF durante a prévia, gerenciar resoluções auditáveis
 * de divergência de unidade por ocorrência de item e controlar o ciclo de vida
 * e a concorrência das reservas no momento do salvamento da remessa.
 */
@Service
public class GerenciadorPreviaAutenticadaService implements HttpSessionListener {

    public static final Duration EXPIRACAO_PADRAO = Duration.ofMinutes(30);
    public static final String ATRIBUTO_SESSAO_GUARD = "DIFORCCI_PREVIA_SESSION_GUARD";
    public static final int TAMANHO_MAX_IDENTIFICADOR_USUARIO = 150;

    private static final int BYTES_TOKEN_ALEATORIO = 32; // 256 bits de entropia

    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, PreviaFiscalArmazenada> previasPorId = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration tempoExpiracao;

    @Autowired
    public GerenciadorPreviaAutenticadaService() {
        this(Clock.systemUTC(), EXPIRACAO_PADRAO);
    }

    public GerenciadorPreviaAutenticadaService(Clock clock, Duration tempoExpiracao) {
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.tempoExpiracao = tempoExpiracao != null ? tempoExpiracao : EXPIRACAO_PADRAO;
    }

    /**
     * Registra uma cópia imutável dos itens fiscais extraídos do PDF associada à
     * sessão autenticada do administrador e retorna um identificador criptograficamente seguro.
     */
    public String registrarPrevia(String sessionId, List<Map<String, Object>> itensExtraidos) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sessão administrativa inválida para registrar a prévia da nota fiscal."
            );
        }

        if (itensExtraidos == null || itensExtraidos.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Não é possível registrar uma prévia sem itens fiscais extraídos."
            );
        }

        limparPreviasExpiradas();

        List<ItemFiscalPrevia> itensImutaveis = construirItensFiscaisImutaveis(itensExtraidos);
        String previaId = gerarIdentificadorSeguro();
        Instant agora = Instant.now(clock);
        Instant expiraEm = agora.plus(tempoExpiracao);

        PreviaFiscalArmazenada previa = new PreviaFiscalArmazenada(
                previaId,
                sessionId.trim(),
                agora,
                expiraEm,
                itensImutaveis
        );

        previasPorId.put(previaId, previa);
        return previaId;
    }

    /**
     * Registra na prévia autenticada a resolução manual e auditável de divergência
     * de unidade para uma ocorrência específica de item (identificada por sua ordem 1..N).
     *
     * Mantém os dados fiscais originais do PDF (ItemFiscalPrevia) 100% imutáveis e
     * adota exclusivamente a unidade cadastrada no catálogo para controle interno.
     */
    public ResolucaoDivergenciaUnidade registrarResolucaoDivergencia(
            String sessionId,
            String previaId,
            int ordem,
            Long produtoId,
            String codigoFabricaInformado,
            String unidadeCatalogoAtual,
            String codigoCatalogoAtual,
            String justificativa,
            Boolean confirmado,
            String usuarioAutenticado) {

        if (sessionId == null || sessionId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sessão administrativa ausente ou inválida para resolver divergência de unidade."
            );
        }

        if (usuarioAutenticado == null || usuarioAutenticado.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Administrador autenticado não identificado na sessão."
            );
        }

        String usuarioNormalizado = usuarioAutenticado.trim();
        if (usuarioNormalizado.length() > TAMANHO_MAX_IDENTIFICADOR_USUARIO) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O identificador do administrador excede o limite de " + TAMANHO_MAX_IDENTIFICADOR_USUARIO + " caracteres."
            );
        }

        if (previaId == null || previaId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O identificador da prévia autenticada é obrigatório."
            );
        }

        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Prévia de remessa não encontrada ou inválida. Analise o PDF novamente."
            );
        }

        if (!previa.sessionId.equals(sessionId.trim())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "A prévia informada pertence a outra sessão e não pode ser utilizada."
            );
        }

        if (confirmado == null || !confirmado) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A confirmação explícita do administrador é obrigatória para resolver a divergência de unidade."
            );
        }

        if (justificativa == null || justificativa.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A justificativa para resolução da divergência de unidade é obrigatória."
            );
        }

        String justificativaNormalizada = justificativa.trim();
        if (justificativaNormalizada.length() < ResolverDivergenciaUnidadeDTO.TAMANHO_MIN_JUSTIFICATIVA) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A justificativa deve conter pelo menos "
                            + ResolverDivergenciaUnidadeDTO.TAMANHO_MIN_JUSTIFICATIVA + " caracteres úteis."
            );
        }
        if (justificativaNormalizada.length() > ResolverDivergenciaUnidadeDTO.TAMANHO_MAX_JUSTIFICATIVA) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A justificativa deve ter no máximo "
                            + ResolverDivergenciaUnidadeDTO.TAMANHO_MAX_JUSTIFICATIVA + " caracteres."
            );
        }

        if (produtoId == null || produtoId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O ID do produto cadastrado no catálogo é obrigatório e deve ser positivo."
            );
        }

        if (unidadeCatalogoAtual == null || unidadeCatalogoAtual.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O produto ID " + produtoId + " não possui unidade de medida válida cadastrada no catálogo."
            );
        }
        String unidadeInternaCatalogo = unidadeCatalogoAtual.trim().toUpperCase();

        Instant agora = Instant.now(clock);

        synchronized (previa) {
            validarEstadoDisponivelParaEdicaoDeResolucao(previa, previaId.trim(), agora);

            if (ordem < 1 || ordem > previa.itensFiscais.size()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "A ordem do item (" + ordem + ") é inválida para esta prévia (total de itens: "
                                + previa.itensFiscais.size() + ")."
                );
            }

            ItemFiscalPrevia itemFiscal = previa.itensFiscais.get(ordem - 1);

            if (codigoFabricaInformado == null || !itemFiscal.codigoFabrica().equals(codigoFabricaInformado.trim())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + ": o código de fábrica informado ('"
                                + (codigoFabricaInformado != null ? codigoFabricaInformado.trim() : "")
                                + "') diverge do código fiscal original da prévia ('" + itemFiscal.codigoFabrica() + "')."
                );
            }

            if (codigoCatalogoAtual == null || !itemFiscal.codigoFabrica().equals(codigoCatalogoAtual.trim())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + ": o código de fábrica da prévia ('" + itemFiscal.codigoFabrica()
                                + "') diverge do código cadastrado para o produto ID " + produtoId
                                + " ('" + (codigoCatalogoAtual != null ? codigoCatalogoAtual.trim() : "não definido") + "')."
                );
            }

            if (unidadeInternaCatalogo.equalsIgnoreCase(itemFiscal.unidade())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + ": não há divergência de unidade entre a nota fiscal ('"
                                + itemFiscal.unidade() + "') e o catálogo ('" + unidadeInternaCatalogo + "')."
                );
            }

            ResolucaoDivergenciaUnidade resolucao = new ResolucaoDivergenciaUnidade(
                    itemFiscal.ordem(),
                    itemFiscal.ocorrenciaDoCodigo(),
                    itemFiscal.codigoFabrica(),
                    produtoId,
                    itemFiscal.quantidade(),
                    itemFiscal.unidade(),
                    unidadeInternaCatalogo,
                    justificativaNormalizada,
                    usuarioNormalizado,
                    agora
            );

            previa.resolucoesPorOrdem.put(ordem, resolucao);
            return resolucao;
        }
    }

    /**
     * Cancela uma resolução de divergência de unidade anteriormente registrada para
     * a ocorrência de item na posição (ordem) informada, retornando o item ao estado pendente.
     */
    public ItemFiscalPrevia cancelarResolucaoDivergencia(String sessionId, String previaId, int ordem) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sessão administrativa ausente ou inválida para cancelar resolução de divergência."
            );
        }

        if (previaId == null || previaId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O identificador da prévia autenticada é obrigatório."
            );
        }

        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Prévia de remessa não encontrada ou inválida. Analise o PDF novamente."
            );
        }

        if (!previa.sessionId.equals(sessionId.trim())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "A prévia informada pertence a outra sessão e não pode ser utilizada."
            );
        }

        Instant agora = Instant.now(clock);

        synchronized (previa) {
            validarEstadoDisponivelParaEdicaoDeResolucao(previa, previaId.trim(), agora);

            if (ordem < 1 || ordem > previa.itensFiscais.size()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "A ordem do item (" + ordem + ") é inválida para esta prévia (total de itens: "
                                + previa.itensFiscais.size() + ")."
                );
            }

            previa.resolucoesPorOrdem.remove(ordem);
            return previa.itensFiscais.get(ordem - 1);
        }
    }

    /**
     * Consulta a resolução registrada para um item específico da prévia (se houver).
     */
    public ResolucaoDivergenciaUnidade obterResolucaoDivergencia(String previaId, int ordem) {
        if (previaId == null || previaId.isBlank()) {
            return null;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return null;
        }
        synchronized (previa) {
            return previa.resolucoesPorOrdem.get(ordem);
        }
    }

    private void validarEstadoDisponivelParaEdicaoDeResolucao(
            PreviaFiscalArmazenada previa,
            String previaId,
            Instant agora) {
        if (previa.estado == EstadoPrevia.CONSUMIDA) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Esta prévia de remessa já foi consumida em um salvamento anterior."
            );
        }
        if (previa.estado == EstadoPrevia.RESULTADO_DESCONHECIDO) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "O resultado da transação anterior para esta prévia é indeterminado. Verifique o histórico de remessas."
            );
        }
        if (previa.estado == EstadoPrevia.EM_PROCESSAMENTO) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Esta prévia de remessa já está sendo processada em um salvamento ativo e não pode ser alterada."
            );
        }
        if (previa.estado == EstadoPrevia.EXPIRADA || !agora.isBefore(previa.expiraEm)) {
            previa.estado = EstadoPrevia.EXPIRADA;
            previa.reservaIdAtiva = null;
            previasPorId.remove(previaId, previa);
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A prévia da nota fiscal expirou. Analise o arquivo PDF novamente."
            );
        }
    }

    /**
     * Reserva atomicamente a prévia para processamento exclusivo da tentativa atual,
     * gerando um identificador único de reserva (reservaId), capturando um snapshot imutável
     * dos itens fiscais e das resoluções de divergência ativas no momento da reserva, e
     * validando que os itens enviados correspondem fielmente aos dados extraídos do PDF.
     */
    public ReservaPrevia reservarEValidarPrevia(SalvarRemessaDTO dto, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Sessão administrativa ausente ou inválida para salvar a remessa."
            );
        }

        if (dto == null || dto.getPreviaId() == null || dto.getPreviaId().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O identificador da prévia autenticada é obrigatório para salvar a remessa."
            );
        }

        String previaId = dto.getPreviaId().trim();
        PreviaFiscalArmazenada previa = previasPorId.get(previaId);

        if (previa == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Prévia de remessa não encontrada ou inválida. Analise o PDF novamente."
            );
        }

        if (!previa.sessionId.equals(sessionId.trim())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "A prévia informada pertence a outra sessão e não pode ser utilizada."
            );
        }

        Instant agora = Instant.now(clock);
        String reservaId;
        Map<Integer, ResolucaoDivergenciaUnidade> snapshotResolucoes;

        synchronized (previa) {
            if (previa.estado == EstadoPrevia.CONSUMIDA) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Esta prévia de remessa já foi consumida em um salvamento anterior."
                );
            }
            if (previa.estado == EstadoPrevia.RESULTADO_DESCONHECIDO) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "O resultado da transação anterior para esta prévia é indeterminado. Verifique o histórico de remessas antes de reenviar o PDF."
                );
            }
            if (previa.estado == EstadoPrevia.EM_PROCESSAMENTO) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Esta prévia de remessa já está sendo processada em outra requisição simultânea."
                );
            }
            if (previa.estado == EstadoPrevia.EXPIRADA || !agora.isBefore(previa.expiraEm)) {
                previa.estado = EstadoPrevia.EXPIRADA;
                previa.reservaIdAtiva = null;
                previasPorId.remove(previaId, previa);
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "A prévia da nota fiscal expirou. Analise o arquivo PDF novamente."
                );
            }

            reservaId = gerarIdentificadorSeguro();
            previa.estado = EstadoPrevia.EM_PROCESSAMENTO;
            previa.reservaIdAtiva = reservaId;
            snapshotResolucoes = Map.copyOf(previa.resolucoesPorOrdem);
        }

        try {
            validarCorrespondenciaFielDosItens(dto.getItens(), previa.itensFiscais, snapshotResolucoes);
            return new ReservaPrevia(previaId, reservaId, previa.itensFiscais, snapshotResolucoes);
        } catch (Throwable ex) {
            liberarReserva(previaId, reservaId);
            throw ex;
        }
    }

    /**
     * Registra sincronização com a transação atual do Spring vinculada exclusivamente
     * ao identificador da reserva (reservaId).
     */
    public boolean registrarSincronizacaoTransacional(String previaId, String reservaId) {
        if (previaId == null || previaId.isBlank() || reservaId == null || reservaId.isBlank()) {
            throw new IllegalArgumentException("Os identificadores da prévia e da reserva são obrigatórios.");
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            try {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_COMMITTED) {
                            confirmarConsumoDefinitivo(previaId, reservaId);
                        } else if (status == STATUS_ROLLED_BACK) {
                            liberarReserva(previaId, reservaId);
                        } else {
                            bloquearPorResultadoTransacionalDesconhecido(previaId, reservaId);
                        }
                    }
                });
                return true;
            } catch (RuntimeException ex) {
                liberarReserva(previaId, reservaId);
                throw ex;
            }
        }
        return false;
    }

    /**
     * Marca definitivamente a prévia como consumida após o commit da transação,
     * somente se o reservaId informado corresponder à reserva ativa atual.
     */
    public boolean confirmarConsumoDefinitivo(String previaId, String reservaId) {
        if (previaId == null || previaId.isBlank() || reservaId == null || reservaId.isBlank()) {
            return false;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return false;
        }
        String reservaNormalizada = reservaId.trim();
        Instant agora = Instant.now(clock);
        synchronized (previa) {
            if (previa.estado != EstadoPrevia.EM_PROCESSAMENTO
                    || !reservaNormalizada.equals(previa.reservaIdAtiva)) {
                return false;
            }
            previa.estado = EstadoPrevia.CONSUMIDA;
            previa.reservaIdAtiva = null;
            previa.finalizadaEm = agora;
            return true;
        }
    }

    /**
     * Libera a prévia quando ocorre falha ou rollback confirmado na transação,
     * somente se o reservaId informado corresponder à reserva ativa atual.
     */
    public boolean liberarReserva(String previaId, String reservaId) {
        if (previaId == null || previaId.isBlank() || reservaId == null || reservaId.isBlank()) {
            return false;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return false;
        }
        String reservaNormalizada = reservaId.trim();
        Instant agora = Instant.now(clock);
        synchronized (previa) {
            if (previa.estado != EstadoPrevia.EM_PROCESSAMENTO
                    || !reservaNormalizada.equals(previa.reservaIdAtiva)) {
                return false;
            }
            previa.reservaIdAtiva = null;
            if (agora.isBefore(previa.expiraEm)) {
                previa.estado = EstadoPrevia.DISPONIVEL;
            } else {
                previa.estado = EstadoPrevia.EXPIRADA;
                previa.finalizadaEm = agora;
            }
            return true;
        }
    }

    /**
     * Bloqueia a prévia quando a transação termina com status desconhecido (STATUS_UNKNOWN).
     */
    public boolean bloquearPorResultadoTransacionalDesconhecido(String previaId, String reservaId) {
        if (previaId == null || previaId.isBlank() || reservaId == null || reservaId.isBlank()) {
            return false;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return false;
        }
        String reservaNormalizada = reservaId.trim();
        Instant agora = Instant.now(clock);
        synchronized (previa) {
            if (previa.estado != EstadoPrevia.EM_PROCESSAMENTO
                    || !reservaNormalizada.equals(previa.reservaIdAtiva)) {
                return false;
            }
            previa.estado = EstadoPrevia.RESULTADO_DESCONHECIDO;
            previa.reservaIdAtiva = null;
            previa.finalizadaEm = agora;
            return true;
        }
    }

    /**
     * Invalida e remove todas as prévias associadas a uma sessão encerrada.
     */
    public void invalidarPreviasDaSessao(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        String sessaoNormalizada = sessionId.trim();
        previasPorId.entrySet().removeIf(entry -> sessaoNormalizada.equals(entry.getValue().sessionId));
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent se) {
        if (se != null && se.getSession() != null) {
            invalidarPreviasDaSessao(se.getSession().getId());
        }
    }

    /**
     * Cria um listener de vínculo para ser anexado à HttpSession e garantir
     * invalidação imediata das prévias quando a sessão for invalidada.
     */
    public HttpSessionBindingListener criarSessionGuard(String sessionId) {
        return new SessionPreviaGuard(sessionId, this);
    }

    EstadoPrevia obterEstadoPrevia(String previaId) {
        if (previaId == null) {
            return null;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return null;
        }
        synchronized (previa) {
            return previa.estado;
        }
    }

    String obterReservaIdAtiva(String previaId) {
        if (previaId == null) {
            return null;
        }
        PreviaFiscalArmazenada previa = previasPorId.get(previaId.trim());
        if (previa == null) {
            return null;
        }
        synchronized (previa) {
            return previa.reservaIdAtiva;
        }
    }

    boolean contemPreviaRegistrada(String previaId) {
        return previaId != null && previasPorId.containsKey(previaId.trim());
    }

    private void validarCorrespondenciaFielDosItens(
            List<SalvarItemRemessaDTO> itensEnviados,
            List<ItemFiscalPrevia> itensOriginais,
            Map<Integer, ResolucaoDivergenciaUnidade> resolucoesSnapshot) {

        if (itensEnviados == null || itensEnviados.size() != itensOriginais.size()) {
            int qtdEnviada = itensEnviados != null ? itensEnviados.size() : 0;
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A quantidade de itens enviada (" + qtdEnviada
                            + ") diverge do total de itens da prévia original (" + itensOriginais.size() + ")."
            );
        }

        Map<String, Integer> contagemOcorrenciaPorCodigo = new HashMap<>();

        for (int i = 0; i < itensOriginais.size(); i++) {
            int posicao = i + 1;
            ItemFiscalPrevia original = itensOriginais.get(i);
            SalvarItemRemessaDTO enviado = itensEnviados.get(i);

            if (enviado == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + posicao + ": dados do item ausentes."
                );
            }

            String codigoEnviado = enviado.getCodigoFabrica() != null ? enviado.getCodigoFabrica().trim() : "";
            if (!original.codigoFabrica().equals(codigoEnviado)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + posicao + ": o código de fábrica enviado ('" + codigoEnviado
                                + "') diverge da prévia original ('" + original.codigoFabrica()
                                + "') ou a ordem dos itens foi alterada."
                );
            }

            int ocorrenciaAtual = contagemOcorrenciaPorCodigo.merge(codigoEnviado, 1, Integer::sum);
            if (ocorrenciaAtual != original.ocorrenciaDoCodigo()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + posicao + ": a ocorrência do código '" + codigoEnviado
                                + "' diverge da ordem registrada na prévia original."
                );
            }

            String unidadeEnviada = enviado.getUnidade() != null ? enviado.getUnidade().trim().toUpperCase() : "";
            if (!original.unidade().equalsIgnoreCase(unidadeEnviada)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + posicao + " (código '" + codigoEnviado
                                + "', ocorrência " + original.ocorrenciaDoCodigo()
                                + "): a unidade enviada ('" + unidadeEnviada
                                + "') diverge da unidade extraída do PDF ('" + original.unidade() + "')."
                );
            }

            BigDecimal qtdEnviada = enviado.getQuantidade();
            if (qtdEnviada == null || original.quantidade().compareTo(qtdEnviada) != 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + posicao + " (código '" + codigoEnviado
                                + "', ocorrência " + original.ocorrenciaDoCodigo()
                                + "): a quantidade enviada (" + qtdEnviada
                                + ") diverge da quantidade extraída do PDF (" + original.quantidade() + ")."
                );
            }

            ResolucaoDivergenciaUnidade resolucao = resolucoesSnapshot != null
                    ? resolucoesSnapshot.get(posicao)
                    : null;
            if (resolucao != null) {
                if (enviado.getProdutoId() == null || enviado.getProdutoId().longValue() != resolucao.produtoId()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Item na posição " + posicao + ": o produtoId enviado (" + enviado.getProdutoId()
                                    + ") diverge do produtoId vinculado na resolução da divergência ("
                                    + resolucao.produtoId() + ")."
                    );
                }
            }
        }
    }

    private List<ItemFiscalPrevia> construirItensFiscaisImutaveis(List<Map<String, Object>> itensExtraidos) {
        List<ItemFiscalPrevia> lista = new ArrayList<>(itensExtraidos.size());
        Map<String, Integer> ocorrenciasPorCodigo = new HashMap<>();

        for (int i = 0; i < itensExtraidos.size(); i++) {
            Map<String, Object> item = itensExtraidos.get(i);
            int ordem = i + 1;

            String codigoBruto = (String) item.get("codigo");
            String codigo = codigoBruto != null ? codigoBruto.trim() : "";
            if (codigo.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + " da prévia não possui código de fábrica válido."
                );
            }

            String unidadeBruta = (String) item.get("unidade");
            String unidade = unidadeBruta != null ? unidadeBruta.trim().toUpperCase() : "";
            if (unidade.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + " da prévia não possui unidade válida."
                );
            }

            Object qtdObj = item.get("quantidade");
            if (!(qtdObj instanceof BigDecimal qtdDecimal) || qtdDecimal.compareTo(BigDecimal.ZERO) <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item na posição " + ordem + " da prévia não possui quantidade válida."
                );
            }

            BigDecimal quantidadeNormalizada = qtdDecimal.setScale(3, RoundingMode.UNNECESSARY);
            int ocorrencia = ocorrenciasPorCodigo.merge(codigo, 1, Integer::sum);

            lista.add(new ItemFiscalPrevia(
                    ordem,
                    ocorrencia,
                    codigo,
                    quantidadeNormalizada,
                    unidade
            ));
        }

        return List.copyOf(lista);
    }

    private String gerarIdentificadorSeguro() {
        byte[] bytesAleatorios = new byte[BYTES_TOKEN_ALEATORIO];
        secureRandom.nextBytes(bytesAleatorios);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytesAleatorios);
    }

    /**
     * Remove prévias expiradas sem jamais remover uma prévia que esteja EM_PROCESSAMENTO.
     */
    private void limparPreviasExpiradas() {
        Instant agora = Instant.now(clock);
        previasPorId.entrySet().removeIf(entry -> {
            PreviaFiscalArmazenada previa = entry.getValue();
            synchronized (previa) {
                if (previa.estado == EstadoPrevia.EM_PROCESSAMENTO) {
                    return false;
                }
                if (previa.estado == EstadoPrevia.EXPIRADA) {
                    return true;
                }
                if (previa.estado == EstadoPrevia.CONSUMIDA
                        || previa.estado == EstadoPrevia.RESULTADO_DESCONHECIDO) {
                    Instant referenciaLimpeza = previa.finalizadaEm != null
                            ? previa.finalizadaEm.plus(tempoExpiracao)
                            : previa.expiraEm;
                    return !agora.isBefore(referenciaLimpeza);
                }
                return !agora.isBefore(previa.expiraEm);
            }
        });
    }

    /**
     * Cópia imutável dos dados fiscais originais de um item extraído do PDF.
     */
    public record ItemFiscalPrevia(
            int ordem,
            int ocorrenciaDoCodigo,
            String codigoFabrica,
            BigDecimal quantidade,
            String unidade
    ) {
    }

    /**
     * Registro imutável e auditável de resolução manual de divergência de unidade
     * vinculada exclusivamente a uma ocorrência específica (ordem) da prévia.
     */
    public record ResolucaoDivergenciaUnidade(
            int ordem,
            int ocorrenciaDoCodigo,
            String codigoFabrica,
            long produtoId,
            BigDecimal quantidadeFiscal,
            String unidadeFiscalPdf,
            String unidadeInternaAdotada,
            String justificativa,
            String resolvidoPor,
            Instant dataResolucao
    ) {
    }

    /**
     * Objeto de reserva retornado ao reservar uma prévia para uma tentativa de salvamento,
     * contendo o identificador da prévia, o identificador único da tentativa (reservaId),
     * a lista imutável de itens fiscais e o snapshot imutável das resoluções de divergência.
     */
    public record ReservaPrevia(
            String previaId,
            String reservaId,
            List<ItemFiscalPrevia> itensFiscais,
            Map<Integer, ResolucaoDivergenciaUnidade> resolucoesPorOrdem
    ) {
        public ReservaPrevia(
                String previaId,
                String reservaId,
                List<ItemFiscalPrevia> itensFiscais) {
            this(previaId, reservaId, itensFiscais, Map.of());
        }

        public ReservaPrevia {
            itensFiscais = itensFiscais != null ? List.copyOf(itensFiscais) : List.of();
            resolucoesPorOrdem = resolucoesPorOrdem != null ? Map.copyOf(resolucoesPorOrdem) : Map.of();
        }
    }

    enum EstadoPrevia {
        DISPONIVEL,
        EM_PROCESSAMENTO,
        CONSUMIDA,
        EXPIRADA,
        RESULTADO_DESCONHECIDO
    }

    private static final class PreviaFiscalArmazenada {
        private final String previaId;
        private final String sessionId;
        private final Instant criadaEm;
        private final Instant expiraEm;
        private final List<ItemFiscalPrevia> itensFiscais;
        private final Map<Integer, ResolucaoDivergenciaUnidade> resolucoesPorOrdem = new HashMap<>();
        private EstadoPrevia estado;
        private String reservaIdAtiva;
        private Instant finalizadaEm;

        private PreviaFiscalArmazenada(
                String previaId,
                String sessionId,
                Instant criadaEm,
                Instant expiraEm,
                List<ItemFiscalPrevia> itensFiscais) {
            this.previaId = previaId;
            this.sessionId = sessionId;
            this.criadaEm = criadaEm;
            this.expiraEm = expiraEm;
            this.itensFiscais = List.copyOf(itensFiscais);
            this.estado = EstadoPrevia.DISPONIVEL;
        }
    }

    private static final class SessionPreviaGuard implements HttpSessionBindingListener {
        private final String sessionId;
        private final GerenciadorPreviaAutenticadaService gerenciador;

        private SessionPreviaGuard(String sessionId, GerenciadorPreviaAutenticadaService gerenciador) {
            this.sessionId = sessionId;
            this.gerenciador = gerenciador;
        }

        @Override
        public void valueUnbound(HttpSessionBindingEvent event) {
            gerenciador.invalidarPreviasDaSessao(sessionId);
        }
    }
}

package com.isadiforcci.remessa.service;

import com.isadiforcci.remessa.dto.ConferirEntradaRemessaDTO;
import com.isadiforcci.remessa.dto.ConferirItemRemessaDTO;
import com.isadiforcci.remessa.dto.LoteEntradaItemDTO;
import com.isadiforcci.remessa.dto.ResolverDivergenciaUnidadeDTO;
import com.isadiforcci.remessa.dto.SalvarItemRemessaDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import com.isadiforcci.remessa.dto.StatusCorrespondencia;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.ItemFiscalPrevia;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.ReservaPrevia;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.ResolucaoDivergenciaUnidade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RemessaService {

    public static final String STATUS_PENDENTE = "PENDENTE";

    private final JdbcTemplate jdbcTemplate;
    private final GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService;

    public RemessaService(JdbcTemplate jdbcTemplate) {
        this(jdbcTemplate, new GerenciadorPreviaAutenticadaService());
    }

    @Autowired
    public RemessaService(
            JdbcTemplate jdbcTemplate,
            GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService) {
        this.jdbcTemplate = jdbcTemplate;
        this.gerenciadorPreviaAutenticadaService = gerenciadorPreviaAutenticadaService != null
                ? gerenciadorPreviaAutenticadaService
                : new GerenciadorPreviaAutenticadaService();
    }

    public List<Map<String, Object>> listarRemessas() {
        String sql = """
            SELECT
                id,
                numero,
                data_recebimento,
                origem,
                observacoes,
                status
            FROM remessas
            ORDER BY data_recebimento DESC, id DESC
            """;

        return jdbcTemplate.queryForList(sql);
    }

    public Map<String, Object> buscarPorIdComItens(Long id) {
        String sqlRemessa = """
            SELECT
                id,
                numero,
                data_recebimento,
                origem,
                observacoes,
                status
            FROM remessas
            WHERE id = ?
            """;

        List<Map<String, Object>> remessas = jdbcTemplate.queryForList(sqlRemessa, id);

        if (remessas.isEmpty()) {
            return null;
        }

        Map<String, Object> remessa = new LinkedHashMap<>(remessas.get(0));

        String sqlItens = """
            SELECT
                ir.id,
                ir.remessa_id,
                ir.produto_id,
                COALESCE(ir.codigo_fabrica_original_nf, p.codigo_fabrica) AS codigo_fabrica,
                ir.codigo_fabrica_original_nf,
                ir.ordem_item_nf,
                ir.ocorrencia_codigo_nf,
                p.nome AS produto_nome,
                ir.quantidade,
                ir.unidade,
                ir.unidade_original_nf,
                ir.divergencia_resolvida,
                ir.justificativa_divergencia,
                ir.divergencia_resolvida_por,
                ir.data_resolucao_divergencia,
                ir.lote,
                ir.validade
            FROM itens_remessa ir
            LEFT JOIN produtos p ON p.id = ir.produto_id
            WHERE ir.remessa_id = ?
            ORDER BY COALESCE(ir.ordem_item_nf, 2147483647), p.nome, ir.id
            """;

        List<Map<String, Object>> itensOriginais = jdbcTemplate.queryForList(sqlItens, id);

        String sqlLotes = """
            SELECT
                lr.id,
                lr.item_remessa_id,
                lr.numero_lote,
                lr.quantidade,
                lr.data_fabricacao,
                lr.data_validade
            FROM lotes_remessa lr
            JOIN itens_remessa ir ON ir.id = lr.item_remessa_id
            WHERE ir.remessa_id = ?
            ORDER BY lr.item_remessa_id ASC, lr.id ASC
            """;

        List<Map<String, Object>> lotesRemessa = jdbcTemplate.queryForList(sqlLotes, id);
        Map<Long, List<Map<String, Object>>> lotesPorItem = new LinkedHashMap<>();
        for (Map<String, Object> lote : lotesRemessa) {
            Object itemIdObj = lote.get("item_remessa_id");
            if (itemIdObj instanceof Number n) {
                long itemId = n.longValue();
                lotesPorItem.computeIfAbsent(itemId, k -> new ArrayList<>())
                        .add(new LinkedHashMap<>(lote));
            }
        }

        List<Map<String, Object>> itens = new ArrayList<>(itensOriginais.size());
        for (Map<String, Object> itemOriginal : itensOriginais) {
            Map<String, Object> item = new LinkedHashMap<>(itemOriginal);
            Object idObj = item.get("id");
            long itemId = (idObj instanceof Number n) ? n.longValue() : -1L;
            item.put("lotes", lotesPorItem.getOrDefault(itemId, List.of()));
            itens.add(item);
        }

        remessa.put("itens", itens);

        return remessa;
    }

    /**
     * Registra na sessão autenticada do servidor a resolução manual e auditável de
     * divergência de unidade para uma ocorrência específica de item da prévia (ordem 1..N),
     * consultando a unidade cadastrada diretamente no catálogo de produtos.
     */
    public Map<String, Object> resolverDivergenciaUnidadePrevia(
            String previaId,
            int ordem,
            ResolverDivergenciaUnidadeDTO dto,
            String sessionId,
            String usuarioAutenticado) {

        if (dto == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Os dados para resolução da divergência de unidade são obrigatórios."
            );
        }

        List<String> errosDto = dto.validar();
        if (!errosDto.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    String.join(" ", errosDto)
            );
        }

        String sqlProduto = """
            SELECT id, nome, codigo_fabrica, unidade
            FROM produtos
            WHERE id = ?
            """;

        List<Map<String, Object>> produtos = jdbcTemplate.queryForList(sqlProduto, dto.getProdutoId());
        if (produtos.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Produto com ID " + dto.getProdutoId() + " não existe no catálogo."
            );
        }

        Map<String, Object> produtoBanco = produtos.get(0);
        String nomeBanco = extrairTextoNormalizado(produtoBanco.get("nome"));
        String codigoBanco = extrairTextoNormalizado(produtoBanco.get("codigo_fabrica"));
        String unidadeBanco = extrairTextoNormalizado(produtoBanco.get("unidade"));

        if (unidadeBanco == null || unidadeBanco.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O produto ID " + dto.getProdutoId() + " não possui unidade de medida válida cadastrada no catálogo."
            );
        }

        ResolucaoDivergenciaUnidade resolucao = gerenciadorPreviaAutenticadaService.registrarResolucaoDivergencia(
                sessionId,
                previaId,
                ordem,
                dto.getProdutoId(),
                dto.getCodigoFabrica(),
                unidadeBanco,
                codigoBanco,
                dto.getJustificativa(),
                dto.getConfirmado(),
                usuarioAutenticado
        );

        Map<String, Object> resposta = new LinkedHashMap<>();
        resposta.put("previaId", previaId != null ? previaId.trim() : null);
        resposta.put("ordem", resolucao.ordem());
        resposta.put("ocorrenciaCodigo", resolucao.ocorrenciaDoCodigo());
        resposta.put("codigo", resolucao.codigoFabrica());
        resposta.put("codigoFabrica", resolucao.codigoFabrica());
        resposta.put("produtoId", resolucao.produtoId());
        resposta.put("nomeProduto", nomeBanco);
        resposta.put("quantidade", resolucao.quantidadeFiscal());
        resposta.put("unidadePdf", resolucao.unidadeFiscalPdf());
        resposta.put("unidadeCadastrada", resolucao.unidadeInternaAdotada());
        resposta.put("unidadeInternaAdotada", resolucao.unidadeInternaAdotada());
        resposta.put("status", StatusCorrespondencia.DIVERGENCIA_RESOLVIDA.name());
        resposta.put("divergenciaResolvida", true);
        resposta.put("justificativaDivergencia", resolucao.justificativa());
        resposta.put("divergenciaResolvidaPor", resolucao.resolvidoPor());
        resposta.put("dataResolucaoDivergencia", resolucao.dataResolucao().toString());
        return resposta;
    }

    /**
     * Cancela a resolução manual de divergência de unidade de um item da prévia antes do salvamento,
     * restaurando o status DIVERGENCIA_UNIDADE para aquela ocorrência.
     */
    public Map<String, Object> cancelarResolucaoDivergenciaUnidadePrevia(
            String previaId,
            int ordem,
            String sessionId) {

        ItemFiscalPrevia itemFiscal = gerenciadorPreviaAutenticadaService.cancelarResolucaoDivergencia(
                sessionId,
                previaId,
                ordem
        );

        Map<String, Object> resposta = new LinkedHashMap<>();
        resposta.put("previaId", previaId != null ? previaId.trim() : null);
        resposta.put("ordem", itemFiscal.ordem());
        resposta.put("ocorrenciaCodigo", itemFiscal.ocorrenciaDoCodigo());
        resposta.put("codigo", itemFiscal.codigoFabrica());
        resposta.put("codigoFabrica", itemFiscal.codigoFabrica());
        resposta.put("quantidade", itemFiscal.quantidade());
        resposta.put("unidadePdf", itemFiscal.unidade());
        resposta.put("status", StatusCorrespondencia.DIVERGENCIA_UNIDADE.name());
        resposta.put("divergenciaResolvida", false);
        return resposta;
    }

    /**
     * Salva cabeçalho e itens de uma remessa de forma atômica (@Transactional),
     * exigindo vínculo válido com uma prévia autenticada na sessão do administrador.
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> salvarRemessa(SalvarRemessaDTO dto, String sessionId) {
        if (dto == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Os dados da remessa são obrigatórios."
            );
        }

        List<String> errosDto = dto.validar();
        if (!errosDto.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    String.join(" ", errosDto)
            );
        }

        ReservaPrevia reserva = null;
        boolean sincronizacaoTransacionalAtiva = false;
        boolean concluidoSemExcecao = false;

        try {
            reserva = validarVinculoPreviaAutenticadaNoServidor(dto, sessionId);
            sincronizacaoTransacionalAtiva =
                    gerenciadorPreviaAutenticadaService.registrarSincronizacaoTransacional(
                            reserva.previaId(),
                            reserva.reservaId()
                    );

            List<ItemFiscalPrevia> itensFiscaisServidor = reserva.itensFiscais();
            Map<Integer, ResolucaoDivergenciaUnidade> resolucoesSnapshot = reserva.resolucoesPorOrdem();
            String numeroNormalizado = dto.getNumero().trim();
            LocalDate dataRecebimento = dto.getDataRecebimento();
            String origemNormalizada = normalizarTextoOpcional(dto.getOrigem());
            String observacoesNormalizadas = normalizarTextoOpcional(dto.getObservacoes());

            verificarDuplicidadeNumeroRemessa(numeroNormalizado);

            List<ItemRemessaValidado> itensValidados = validarItensNoBanco(
                    dto.getItens(),
                    itensFiscaisServidor,
                    resolucoesSnapshot
            );

            long remessaId = inserirCabecalhoRemessa(
                    numeroNormalizado,
                    dataRecebimento,
                    origemNormalizada,
                    observacoesNormalizadas
            );

            inserirItensRemessa(remessaId, itensValidados);

            long totalDivergenciasResolvidas = itensValidados.stream()
                    .filter(ItemRemessaValidado::divergenciaResolvida)
                    .count();

            Map<String, Object> resultado = new LinkedHashMap<>();
            resultado.put("id", remessaId);
            resultado.put("numero", numeroNormalizado);
            resultado.put("data_recebimento", dataRecebimento.toString());
            resultado.put("dataRecebimento", dataRecebimento.toString());
            resultado.put("origem", origemNormalizada);
            resultado.put("observacoes", observacoesNormalizadas);
            resultado.put("status", STATUS_PENDENTE);
            resultado.put("total_itens", itensValidados.size());
            resultado.put("totalItens", itensValidados.size());
            resultado.put("divergencias_resolvidas", totalDivergenciasResolvidas);

            concluidoSemExcecao = true;
            return resultado;
        } finally {
            if (reserva != null && !sincronizacaoTransacionalAtiva) {
                if (concluidoSemExcecao) {
                    gerenciadorPreviaAutenticadaService.confirmarConsumoDefinitivo(
                            reserva.previaId(),
                            reserva.reservaId()
                    );
                } else {
                    gerenciadorPreviaAutenticadaService.liberarReserva(
                            reserva.previaId(),
                            reserva.reservaId()
                    );
                }
            }
        }
    }

    /**
     * Valida obrigatoriamente o vínculo entre o DTO de salvamento, a sessão autenticada
     * e a cópia imutável dos dados fiscais da prévia armazenada no servidor,
     * retornando a reserva exclusiva vinculada a um reservaId único.
     */
    protected ReservaPrevia validarVinculoPreviaAutenticadaNoServidor(
            SalvarRemessaDTO dto,
            String sessionId) {
        return gerenciadorPreviaAutenticadaService.reservarEValidarPrevia(dto, sessionId);
    }

    private void verificarDuplicidadeNumeroRemessa(String numeroNormalizado) {
        String sql = "SELECT COUNT(*) FROM remessas WHERE numero = ?";
        Integer total = jdbcTemplate.queryForObject(sql, Integer.class, numeroNormalizado);
        if (total != null && total > 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Já existe uma remessa registrada com o número '" + numeroNormalizado + "'."
            );
        }
    }

    private List<ItemRemessaValidado> validarItensNoBanco(
            List<SalvarItemRemessaDTO> itensEnviados,
            List<ItemFiscalPrevia> itensFiscaisServidor,
            Map<Integer, ResolucaoDivergenciaUnidade> resolucoesSnapshot) {

        List<ItemRemessaValidado> validados = new ArrayList<>(itensFiscaisServidor.size());

        // SELECT ... FOR UPDATE bloqueia a linha do produto no catálogo durante a transação,
        // impedindo alterações concorrentes de unidade ou código entre a validação e o INSERT.
        String sqlProduto = """
            SELECT id, nome, codigo_fabrica, unidade
            FROM produtos
            WHERE id = ?
            FOR UPDATE
            """;

        for (int i = 0; i < itensFiscaisServidor.size(); i++) {
            int ordem = i + 1;
            SalvarItemRemessaDTO itemEnviado = itensEnviados.get(i);
            ItemFiscalPrevia itemServidor = itensFiscaisServidor.get(i);
            ResolucaoDivergenciaUnidade resolucao = resolucoesSnapshot != null
                    ? resolucoesSnapshot.get(ordem)
                    : null;

            if (itemEnviado.getProdutoId() == null || itemEnviado.getProdutoId() <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item " + ordem + ": o ID do produto cadastrado é obrigatório e deve ser positivo."
                );
            }

            List<Map<String, Object>> produtos = jdbcTemplate.queryForList(sqlProduto, itemEnviado.getProdutoId());
            if (produtos.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item " + ordem + ": produto com ID " + itemEnviado.getProdutoId() + " não existe no catálogo."
                );
            }

            Map<String, Object> produtoBanco = produtos.get(0);
            String codigoBanco = extrairTextoNormalizado(produtoBanco.get("codigo_fabrica"));
            String unidadeBanco = extrairTextoNormalizado(produtoBanco.get("unidade"));

            String codigoFiscalServidor = itemServidor.codigoFabrica();
            if (codigoBanco == null || !codigoBanco.equals(codigoFiscalServidor)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item " + ordem + ": o código de fábrica da prévia ('" + codigoFiscalServidor
                                + "') diverge do código cadastrado para o produto ID " + itemEnviado.getProdutoId()
                                + " ('" + (codigoBanco != null ? codigoBanco : "não definido") + "')."
                );
            }

            if (unidadeBanco == null || unidadeBanco.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Item " + ordem + ": o produto ID " + itemEnviado.getProdutoId()
                                + " não possui unidade de medida válida cadastrada no catálogo."
                );
            }

            String unidadeBancoNormalizada = unidadeBanco.trim().toUpperCase();
            String unidadeFiscalServidor = itemServidor.unidade().trim().toUpperCase();

            if (resolucao == null) {
                if (!unidadeBancoNormalizada.equalsIgnoreCase(unidadeFiscalServidor)) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Item " + ordem + ": a unidade da prévia ('" + unidadeFiscalServidor
                                    + "') é incompatível com a unidade cadastrada para o produto ID " + itemEnviado.getProdutoId()
                                    + " ('" + unidadeBancoNormalizada + "')."
                    );
                }

                validados.add(new ItemRemessaValidado(
                        itemEnviado.getProdutoId(),
                        codigoFiscalServidor,
                        itemServidor.ordem(),
                        itemServidor.ocorrenciaDoCodigo(),
                        itemServidor.quantidade(),
                        unidadeBancoNormalizada,
                        unidadeFiscalServidor,
                        false,
                        null,
                        null,
                        null
                ));
            } else {
                if (itemEnviado.getProdutoId().longValue() != resolucao.produtoId()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Item " + ordem + ": o produtoId enviado (" + itemEnviado.getProdutoId()
                                    + ") diverge do produtoId vinculado na resolução da divergência ("
                                    + resolucao.produtoId() + ")."
                    );
                }

                if (unidadeBancoNormalizada.equalsIgnoreCase(unidadeFiscalServidor)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Item " + ordem + ": a unidade cadastrada do produto ID " + itemEnviado.getProdutoId()
                                    + " foi alterada no catálogo para '" + unidadeBancoNormalizada
                                    + "' e não diverge mais da nota fiscal. Desfaça a resolução antes de salvar."
                    );
                }

                if (!unidadeBancoNormalizada.equalsIgnoreCase(resolucao.unidadeInternaAdotada())) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Item " + ordem + ": a unidade cadastrada do produto ID " + itemEnviado.getProdutoId()
                                    + " foi alterada no catálogo após a resolução da divergência (unidade confirmada na resolução: '"
                                    + resolucao.unidadeInternaAdotada() + "', unidade atual no catálogo: '"
                                    + unidadeBancoNormalizada + "'). Reconfirme a resolução antes de salvar."
                    );
                }

                validados.add(new ItemRemessaValidado(
                        itemEnviado.getProdutoId(),
                        codigoFiscalServidor,
                        itemServidor.ordem(),
                        itemServidor.ocorrenciaDoCodigo(),
                        itemServidor.quantidade(),
                        unidadeBancoNormalizada,
                        unidadeFiscalServidor,
                        true,
                        resolucao.justificativa(),
                        resolucao.resolvidoPor(),
                        resolucao.dataResolucao()
                ));
            }
        }

        return validados;
    }

    private long inserirCabecalhoRemessa(
            String numero,
            LocalDate dataRecebimento,
            String origem,
            String observacoes) {

        String sqlInsertRemessa = """
            INSERT INTO remessas (numero, data_recebimento, origem, observacoes, status)
            VALUES (?, ?, ?, ?, ?)
            """;

        KeyHolder keyHolder = new GeneratedKeyHolder();

        try {
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(
                        sqlInsertRemessa,
                        Statement.RETURN_GENERATED_KEYS
                );
                ps.setString(1, numero);
                ps.setDate(2, Date.valueOf(dataRecebimento));
                if (origem != null) {
                    ps.setString(3, origem);
                } else {
                    ps.setNull(3, Types.VARCHAR);
                }
                if (observacoes != null) {
                    ps.setString(4, observacoes);
                } else {
                    ps.setNull(4, Types.VARCHAR);
                }
                ps.setString(5, STATUS_PENDENTE);
                return ps;
            }, keyHolder);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Já existe uma remessa registrada com o número '" + numero + "'.",
                    ex
            );
        } catch (DataIntegrityViolationException ex) {
            if (isViolacaoUnicidadeNumero(ex)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Já existe uma remessa registrada com o número '" + numero + "'.",
                        ex
                );
            }
            throw ex;
        }

        Number chaveGerada = extrairIdGerado(keyHolder);
        if (chaveGerada == null) {
            throw new IllegalStateException("Não foi possível recuperar o ID gerado para a remessa.");
        }

        return chaveGerada.longValue();
    }

    private void inserirItensRemessa(long remessaId, List<ItemRemessaValidado> itensValidados) {
        String sqlInsertItem = """
            INSERT INTO itens_remessa (
                remessa_id,
                produto_id,
                codigo_fabrica_original_nf,
                ordem_item_nf,
                ocorrencia_codigo_nf,
                quantidade,
                unidade,
                unidade_original_nf,
                divergencia_resolvida,
                justificativa_divergencia,
                divergencia_resolvida_por,
                data_resolucao_divergencia,
                lote,
                validade
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

        for (ItemRemessaValidado item : itensValidados) {
            jdbcTemplate.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(sqlInsertItem);
                ps.setLong(1, remessaId);
                ps.setLong(2, item.produtoId());
                ps.setString(3, item.codigoFabricaOriginalNf());
                ps.setInt(4, item.ordemItemNf());
                ps.setInt(5, item.ocorrenciaCodigoNf());
                ps.setBigDecimal(6, item.quantidade());
                ps.setString(7, item.unidadeInterna());
                ps.setString(8, item.unidadeOriginalNf());
                ps.setInt(9, item.divergenciaResolvida() ? 1 : 0);
                if (item.divergenciaResolvida()) {
                    ps.setString(10, item.justificativaDivergencia());
                    ps.setString(11, item.divergenciaResolvidaPor());
                    LocalDateTime utcDateTime = LocalDateTime.ofInstant(
                            item.dataResolucaoDivergencia(),
                            ZoneOffset.UTC
                    );
                    ps.setTimestamp(12, Timestamp.valueOf(utcDateTime));
                } else {
                    ps.setNull(10, Types.VARCHAR);
                    ps.setNull(11, Types.VARCHAR);
                    ps.setNull(12, Types.TIMESTAMP);
                }
                ps.setNull(13, Types.VARCHAR);
                ps.setNull(14, Types.DATE);
                return ps;
            });
        }
    }

    private boolean isViolacaoUnicidadeNumero(Throwable ex) {
        Throwable atual = ex;
        while (atual != null) {
            if (atual instanceof DuplicateKeyException) {
                return true;
            }
            if (atual instanceof SQLException sqlEx) {
                if (sqlEx.getErrorCode() == 1062 || "23505".equals(sqlEx.getSQLState())) {
                    return true;
                }
                String msg = sqlEx.getMessage();
                if (msg != null && msg.toLowerCase().contains("duplicate entry")) {
                    return true;
                }
            }
            atual = atual.getCause();
        }
        return false;
    }

    private Number extrairIdGerado(KeyHolder keyHolder) {
        if (keyHolder.getKeyList().isEmpty()) {
            return null;
        }
        Map<String, Object> keys = keyHolder.getKeys();
        if (keys != null) {
            if (keys.size() == 1) {
                return keyHolder.getKey();
            }
            Object idVal = keys.get("id");
            if (idVal instanceof Number n) {
                return n;
            }
            Object genKey = keys.get("GENERATED_KEY");
            if (genKey instanceof Number n) {
                return n;
            }
        }
        return keyHolder.getKey();
    }

    private String normalizarTextoOpcional(String valor) {
        if (valor == null) {
            return null;
        }
        String limpo = valor.trim();
        return limpo.isEmpty() ? null : limpo;
    }

    private String extrairTextoNormalizado(Object valor) {
        if (valor == null) {
            return null;
        }
        String limpo = valor.toString().trim();
        return limpo.isEmpty() ? null : limpo;
    }

    private record ItemRemessaValidado(
            long produtoId,
            String codigoFabricaOriginalNf,
            int ordemItemNf,
            int ocorrenciaCodigoNf,
            BigDecimal quantidade,
            String unidadeInterna,
            String unidadeOriginalNf,
            boolean divergenciaResolvida,
            String justificativaDivergencia,
            String divergenciaResolvidaPor,
            Instant dataResolucaoDivergencia
    ) {
    }

    // ==================== FASE 5: CONFERÊNCIA FÍSICA E ENTRADA NO ESTOQUE ====================

    public static final String STATUS_CONCLUIDA = "CONCLUIDA";
    public static final String TIPO_MOVIMENTACAO_ENTRADA = "ENTRADA";

    /**
     * Realiza a conferência física dos lotes e registra a entrada no estoque de uma remessa PENDENTE
     * em uma única transação atômica com bloqueio pessimista (SELECT ... FOR UPDATE).
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> conferirEntradaRemessa(
            Long remessaId,
            ConferirEntradaRemessaDTO dto,
            String usuarioAutenticado) {

        if (remessaId == null || remessaId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O identificador da remessa é obrigatório e deve ser positivo."
            );
        }

        if (dto == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Os dados dos lotes para conferência de entrada são obrigatórios."
            );
        }

        List<String> errosDto = dto.validar();
        if (!errosDto.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    String.join(" ", errosDto)
            );
        }

        String sqlLockRemessa = """
            SELECT id, numero, status
            FROM remessas
            WHERE id = ?
            FOR UPDATE
            """;

        List<Map<String, Object>> remessas = jdbcTemplate.queryForList(sqlLockRemessa, remessaId);
        if (remessas.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Remessa não encontrada."
            );
        }

        Map<String, Object> remessaBanco = remessas.get(0);
        String numeroRemessa = extrairTextoNormalizado(remessaBanco.get("numero"));
        String statusAtual = extrairTextoNormalizado(remessaBanco.get("status"));

        if (!STATUS_PENDENTE.equalsIgnoreCase(statusAtual)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A remessa #" + (numeroRemessa != null ? numeroRemessa : remessaId)
                            + " já foi conferida e encontra-se com status " + statusAtual + "."
            );
        }

        Integer totalLotesExistentes = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM lotes_remessa lr
                JOIN itens_remessa ir ON ir.id = lr.item_remessa_id
                WHERE ir.remessa_id = ?
                """,
                Integer.class,
                remessaId
        );
        if (totalLotesExistentes != null && totalLotesExistentes > 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A remessa #" + (numeroRemessa != null ? numeroRemessa : remessaId)
                            + " já possui lotes de entrada registrados no estoque."
            );
        }

        String sqlLockItens = """
            SELECT
                ir.id,
                ir.produto_id,
                COALESCE(ir.codigo_fabrica_original_nf, p.codigo_fabrica) AS codigo_fabrica,
                ir.ordem_item_nf,
                ir.quantidade,
                ir.unidade
            FROM itens_remessa ir
            LEFT JOIN produtos p ON p.id = ir.produto_id
            WHERE ir.remessa_id = ?
            ORDER BY COALESCE(ir.ordem_item_nf, 2147483647), ir.id
            FOR UPDATE
            """;

        List<Map<String, Object>> itensBanco = jdbcTemplate.queryForList(sqlLockItens, remessaId);
        if (itensBanco.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A remessa não possui itens registrados para conferência."
            );
        }

        Map<Long, Map<String, Object>> mapaItensBanco = new LinkedHashMap<>();
        for (Map<String, Object> itemRow : itensBanco) {
            long idItem = ((Number) itemRow.get("id")).longValue();
            mapaItensBanco.put(idItem, itemRow);
        }

        List<ConferirItemRemessaDTO> itensEnviados = dto.getItens();
        for (ConferirItemRemessaDTO itemEnviado : itensEnviados) {
            Long idEnviado = itemEnviado.getItemRemessaId();
            if (!mapaItensBanco.containsKey(idEnviado)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "O item de remessa ID " + idEnviado + " não pertence à remessa #"
                                + (numeroRemessa != null ? numeroRemessa : remessaId) + "."
                );
            }
        }

        if (itensEnviados.size() != mapaItensBanco.size()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Todos os itens da remessa devem ser conferidos. Itens na remessa: "
                            + mapaItensBanco.size() + ", itens enviados: " + itensEnviados.size() + "."
            );
        }

        // Valida a soma exata das quantidades dos lotes para cada item antes de qualquer escrita
        for (ConferirItemRemessaDTO itemEnviado : itensEnviados) {
            Map<String, Object> itemBanco = mapaItensBanco.get(itemEnviado.getItemRemessaId());
            BigDecimal quantidadeEsperada = converterParaBigDecimal(itemBanco.get("quantidade"));
            String unidadeItem = extrairTextoNormalizado(itemBanco.get("unidade"));
            String codigoItem = extrairTextoNormalizado(itemBanco.get("codigo_fabrica"));

            BigDecimal somaLotes = BigDecimal.ZERO;
            for (LoteEntradaItemDTO lote : itemEnviado.getLotes()) {
                somaLotes = somaLotes.add(lote.getQuantidade());
            }

            if (somaLotes.compareTo(quantidadeEsperada) != 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "A soma das quantidades dos lotes (" + somaLotes.setScale(3, RoundingMode.UNNECESSARY)
                                + " " + (unidadeItem != null ? unidadeItem : "")
                                + ") do item " + (codigoItem != null ? codigoItem : "#" + itemEnviado.getItemRemessaId())
                                + " difere da quantidade registrada na remessa ("
                                + quantidadeEsperada.setScale(3, RoundingMode.UNNECESSARY) + " " + (unidadeItem != null ? unidadeItem : "") + ")."
                );
            }
        }

        String sqlInsertLote = """
            INSERT INTO lotes_remessa (item_remessa_id, numero_lote, quantidade, data_validade)
            VALUES (?, ?, ?, ?)
            """;

        String sqlInsertMovimentacao = """
            INSERT INTO movimentacoes_estoque (
                item_remessa_id,
                tipo,
                quantidade,
                referencia,
                observacoes,
                lote_remessa_id
            ) VALUES (?, ?, ?, ?, ?, ?)
            """;

        String autorConferencia = (usuarioAutenticado != null && !usuarioAutenticado.isBlank())
                ? usuarioAutenticado.trim()
                : "ADMIN";
        String referenciaMovimentacao = "REMESSA #" + (numeroRemessa != null ? numeroRemessa : remessaId);

        int totalLotesInseridos = 0;
        int totalMovimentacoesInseridas = 0;

        for (ConferirItemRemessaDTO itemEnviado : itensEnviados) {
            long itemRemessaId = itemEnviado.getItemRemessaId();

            for (LoteEntradaItemDTO lote : itemEnviado.getLotes()) {
                String numeroLoteLimpo = lote.getNumeroLote().trim();
                BigDecimal qtdLote = lote.getQuantidade().setScale(3, RoundingMode.UNNECESSARY);
                LocalDate validadeLote = lote.getDataValidade();

                KeyHolder loteKeyHolder = new GeneratedKeyHolder();
                jdbcTemplate.update(connection -> {
                    PreparedStatement ps = connection.prepareStatement(sqlInsertLote, Statement.RETURN_GENERATED_KEYS);
                    ps.setLong(1, itemRemessaId);
                    ps.setString(2, numeroLoteLimpo);
                    ps.setBigDecimal(3, qtdLote);
                    ps.setDate(4, Date.valueOf(validadeLote));
                    return ps;
                }, loteKeyHolder);

                Number loteKey = extrairIdGerado(loteKeyHolder);
                if (loteKey == null) {
                    throw new IllegalStateException("Não foi possível obter o ID gerado para o lote " + numeroLoteLimpo + ".");
                }
                long loteRemessaId = loteKey.longValue();
                totalLotesInseridos++;

                String obsMov = "Entrada física conferida por " + autorConferencia + " - Lote " + numeroLoteLimpo;
                jdbcTemplate.update(connection -> {
                    PreparedStatement ps = connection.prepareStatement(sqlInsertMovimentacao);
                    ps.setLong(1, itemRemessaId);
                    ps.setString(2, TIPO_MOVIMENTACAO_ENTRADA);
                    ps.setBigDecimal(3, qtdLote);
                    ps.setString(4, referenciaMovimentacao);
                    ps.setString(5, obsMov);
                    ps.setLong(6, loteRemessaId);
                    return ps;
                });
                totalMovimentacoesInseridas++;
            }
        }

        int linhasStatus = jdbcTemplate.update(
                "UPDATE remessas SET status = ? WHERE id = ? AND status = ?",
                STATUS_CONCLUIDA,
                remessaId,
                STATUS_PENDENTE
        );
        if (linhasStatus != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "A remessa #" + (numeroRemessa != null ? numeroRemessa : remessaId)
                            + " já foi processada por outra operação simultânea."
            );
        }

        Map<String, Object> resposta = new LinkedHashMap<>();
        resposta.put("id", remessaId);
        resposta.put("numero", numeroRemessa);
        resposta.put("status", STATUS_CONCLUIDA);
        resposta.put("total_itens", itensEnviados.size());
        resposta.put("totalItens", itensEnviados.size());
        resposta.put("total_lotes", totalLotesInseridos);
        resposta.put("totalLotes", totalLotesInseridos);
        resposta.put("total_movimentacoes", totalMovimentacoesInseridas);
        resposta.put("totalMovimentacoes", totalMovimentacoesInseridas);
        resposta.put("conferido_por", autorConferencia);
        resposta.put("conferidoPor", autorConferencia);
        return resposta;
    }

    private BigDecimal converterParaBigDecimal(Object valor) {
        if (valor instanceof BigDecimal bd) {
            return bd;
        }
        if (valor instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        return new BigDecimal(String.valueOf(valor));
    }
}

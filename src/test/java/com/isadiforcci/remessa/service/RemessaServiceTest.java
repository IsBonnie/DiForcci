package com.isadiforcci.remessa.service;

import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;
import com.isadiforcci.remessa.controller.RemessaController;
import com.isadiforcci.remessa.dto.PreviaItemRemessaDTO;
import com.isadiforcci.remessa.dto.ResolverDivergenciaUnidadeDTO;
import com.isadiforcci.remessa.dto.SalvarItemRemessaDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import com.isadiforcci.remessa.dto.StatusCorrespondencia;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.EstadoPrevia;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.ReservaPrevia;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RemessaServiceTest {

    private static final String SESSAO_ADMIN_1 = "sessao-admin-autenticada-001";
    private static final String SESSAO_ADMIN_2 = "sessao-admin-autenticada-002";

    private FakeJdbcTemplate fakeJdbcTemplate;
    private RemessaService remessaServiceLeitura;
    private RemessaController remessaController;

    private MutableClock relogioTeste;
    private GerenciadorPreviaAutenticadaService gerenciadorPrevia;
    private TransactionalInMemoryDatabase dbTransacional;
    private RemessaService remessaServiceTransacional;

    @BeforeEach
    void setUp() {
        fakeJdbcTemplate = new FakeJdbcTemplate();
        remessaServiceLeitura = new RemessaService(fakeJdbcTemplate);
        remessaController = new RemessaController(remessaServiceLeitura);

        relogioTeste = new MutableClock(Instant.parse("2026-11-18T12:00:00Z"), ZoneId.of("UTC"));
        gerenciadorPrevia = new GerenciadorPreviaAutenticadaService(
                relogioTeste,
                GerenciadorPreviaAutenticadaService.EXPIRACAO_PADRAO
        );

        dbTransacional = new TransactionalInMemoryDatabase();
        dbTransacional.cadastrarProduto(5L, "Queijo Mussarela", "250", "KG");
        dbTransacional.cadastrarProduto(16L, "Nata 300g", "500", "UN");

        DataSource dataSource = dbTransacional.createDataSource();
        JdbcTemplate jdbcTemplateReal = new JdbcTemplate(dataSource);
        DataSourceTransactionManager txManager = new DataSourceTransactionManager(dataSource);

        RemessaService target = new RemessaService(jdbcTemplateReal, gerenciadorPrevia);
        TransactionInterceptor txInterceptor = new TransactionInterceptor(
                txManager,
                new AnnotationTransactionAttributeSource()
        );

        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(txInterceptor);
        remessaServiceTransacional = (RemessaService) proxyFactory.getProxy();
    }

    private String registrarPreviaPadraoDoisItens(String sessionId) {
        return gerenciadorPrevia.registrarPrevia(sessionId, List.of(
                Map.of("codigo", "250", "unidade", "KG", "quantidade", new BigDecimal("1222.400")),
                Map.of("codigo", "500", "unidade", "UN", "quantidade", new BigDecimal("96.125"))
        ));
    }

    private String registrarPreviaUmItem(String sessionId, String codigo, String unidade, BigDecimal quantidade) {
        return gerenciadorPrevia.registrarPrevia(sessionId, List.of(
                Map.of("codigo", codigo, "unidade", unidade, "quantidade", quantidade)
        ));
    }

    // =========================================================================
    // TESTES DE LEITURA E HISTÓRICO (ETAPA 1)
    // =========================================================================

    @Test
    @DisplayName("Retorna remessa com seus itens associados quando encontrada")
    void buscarPorIdComItensSucesso() {
        fakeJdbcTemplate.definirRemessa(1L, Map.of(
                "id", 1,
                "numero", "58334",
                "data_recebimento", "2026-11-15",
                "origem", "Laticínios Alto Alegre",
                "observacoes", "Carga completa",
                "status", "PENDENTE"
        ));

        fakeJdbcTemplate.definirItens(1L, List.of(
                Map.of(
                        "id", 101,
                        "remessa_id", 1,
                        "produto_id", 5,
                        "codigo_fabrica", "5",
                        "produto_nome", "Queijo Mussarela",
                        "quantidade", new BigDecimal("1222.400"),
                        "unidade", "KG",
                        "lote", "LOTE-01",
                        "validade", "2027-01-10"
                ),
                Map.of(
                        "id", 102,
                        "remessa_id", 1,
                        "produto_id", 16,
                        "codigo_fabrica", "16",
                        "produto_nome", "Nata 300g",
                        "quantidade", new BigDecimal("96.000"),
                        "unidade", "UN",
                        "lote", "LOTE-02",
                        "validade", "2026-12-20"
                )
        ));

        Map<String, Object> resultado = remessaServiceLeitura.buscarPorIdComItens(1L);

        assertNotNull(resultado);
        assertEquals(1, resultado.get("id"));
        assertEquals("58334", resultado.get("numero"));
        assertEquals("Laticínios Alto Alegre", resultado.get("origem"));
        assertEquals("PENDENTE", resultado.get("status"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itens = (List<Map<String, Object>>) resultado.get("itens");
        assertNotNull(itens);
        assertEquals(2, itens.size());
        assertEquals("Queijo Mussarela", itens.get(0).get("produto_nome"));
        assertEquals("5", itens.get(0).get("codigo_fabrica"));
        assertEquals("KG", itens.get(0).get("unidade"));
        assertEquals("Nata 300g", itens.get(1).get("produto_nome"));

        ResponseEntity<?> response = remessaController.buscarPorId(1L);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(resultado, response.getBody());
    }

    @Test
    @DisplayName("Retorna remessa com lista vazia de itens quando a remessa não possui itens")
    void buscarPorIdSemItens() {
        fakeJdbcTemplate.definirRemessa(2L, Map.of(
                "id", 2,
                "numero", "99999",
                "data_recebimento", "2026-11-17",
                "origem", "Fornecedor Teste",
                "observacoes", "Sem itens",
                "status", "PENDENTE"
        ));
        fakeJdbcTemplate.definirItens(2L, Collections.emptyList());

        Map<String, Object> resultado = remessaServiceLeitura.buscarPorIdComItens(2L);

        assertNotNull(resultado);
        assertEquals(2, resultado.get("id"));
        assertEquals("99999", resultado.get("numero"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itens = (List<Map<String, Object>>) resultado.get("itens");
        assertNotNull(itens);
        assertTrue(itens.isEmpty());
    }

    @Test
    @DisplayName("Retorna null e 404 Not Found quando a remessa não existir")
    void buscarPorIdNaoEncontrada() {
        Map<String, Object> resultado = remessaServiceLeitura.buscarPorIdComItens(999L);
        assertNull(resultado);

        ResponseEntity<?> response = remessaController.buscarPorId(999L);
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) response.getBody();
        assertNotNull(body);
        assertEquals("Remessa não encontrada.", body.get("erro"));
    }

    @Test
    @DisplayName("Lista todas as remessas cadastradas")
    void listarRemessas() {
        fakeJdbcTemplate.definirListaRemessas(List.of(
                Map.of("id", 1, "numero", "58334", "status", "PENDENTE"),
                Map.of("id", 2, "numero", "56771", "status", "ATIVA")
        ));

        List<Map<String, Object>> remessas = remessaServiceLeitura.listarRemessas();
        assertEquals(2, remessas.size());
        assertEquals("58334", remessas.get(0).get("numero"));
        assertEquals("56771", remessas.get(1).get("numero"));
    }

    // =========================================================================
    // TESTES DE VÍNCULO SEGURO DE PRÉVIA E SALVAMENTO TRANSACIONAL (FASES 4.2 E 4.3)
    // =========================================================================

    @Test
    @DisplayName("Salva remessa válida vinculada à sessão correta preservando DECIMAL(12,3)")
    void deveSalvarRemessaValidaVinculadaASessaoCorreta() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "  0058334  ",
                LocalDate.of(2026, 11, 18),
                "  Laticínios Alto Alegre  ",
                "  Recebido conferido  ",
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.4"), "kg"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN")
                )
        );

        Map<String, Object> resposta = remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);

        assertNotNull(resposta);
        assertEquals(1L, resposta.get("id"));
        assertEquals("0058334", resposta.get("numero"));
        assertEquals("2026-11-18", resposta.get("data_recebimento"));
        assertEquals("Laticínios Alto Alegre", resposta.get("origem"));
        assertEquals("Recebido conferido", resposta.get("observacoes"));
        assertEquals("PENDENTE", resposta.get("status"));
        assertEquals(2, resposta.get("total_itens"));

        assertEquals(1, dbTransacional.commitCount);
        assertEquals(0, dbTransacional.rollbackCount);
        assertEquals(1, dbTransacional.remessasCommitadas.size());
        assertEquals(2, dbTransacional.itensCommitados.size());

        assertTrue(dbTransacional.usouSetBigDecimalParaQuantidades);
        assertFalse(dbTransacional.usouSetDoubleEmQualquerParametro);
        assertEquals(new BigDecimal("1222.400"), dbTransacional.itensCommitados.get(0).get("quantidade"));
        assertEquals(new BigDecimal("96.125"), dbTransacional.itensCommitados.get(1).get("quantidade"));
    }

    @Test
    @DisplayName("Gera identificador de prévia aleatório, criptograficamente seguro e não previsível")
    void deveGerarIdentificadorAleatorioENaoPrevisivel() {
        Set<String> idsGerados = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String id = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));
            assertNotNull(id);
            assertTrue(id.length() >= 32, "Identificador deve ter pelo menos 256 bits codificados");
            assertFalse(id.contains(" "), "Identificador não deve conter espaços");
            assertTrue(idsGerados.add(id), "Identificadores nunca devem colidir");
        }
    }

    @Test
    @DisplayName("Rejeita salvamento quando o código de fábrica foi adulterado em relação à prévia")
    void deveRejeitarCodigoAdulterado() {
        // Cadastra também o produto de código 500 (ID 16) em KG para provar que a rejeição
        // ocorre pela divergência com a prévia do PDF, mesmo que o produto existisse no banco
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("100.000"));

        SalvarRemessaDTO dtoAdulterado = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("500", 16L, new BigDecimal("100.000"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoAdulterado, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("diverge da prévia original"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Rejeita salvamento quando a quantidade foi adulterada em relação à prévia")
    void deveRejeitarQuantidadeAdulterada() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("100.000"));

        SalvarRemessaDTO dtoAdulterado = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("100.001"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoAdulterado, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("quantidade enviada (100.001) diverge da quantidade extraída do PDF (100.000)"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Rejeita salvamento quando a unidade foi adulterada em relação à prévia")
    void deveRejeitarUnidadeAdulterada() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("100.000"));

        SalvarRemessaDTO dtoAdulterado = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("100.000"), "UN"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoAdulterado, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("unidade enviada ('UN') diverge da unidade extraída do PDF ('KG')"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Rejeita salvamento quando a ordem dos itens foi alterada em relação à prévia")
    void deveRejeitarOrdemAlteradaDosItens() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        // Inverte a ordem do item 1 (250) com o item 2 (500)
        SalvarRemessaDTO dtoOrdemInvertida = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN"),
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.400"), "KG")
                )
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoOrdemInvertida, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Item na posição 1"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Valida código repetido na nota respeitando a ordem e quantidade de cada ocorrência")
    void deveValidarCodigoRepetidoComOcorrenciasDiferentes() {
        // Nota fiscal com duas ocorrências do código 250 (lotes distintos no PDF: 80.500 KG e 45.250 KG)
        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_ADMIN_1, List.of(
                Map.of("codigo", "250", "unidade", "KG", "quantidade", new BigDecimal("80.500")),
                Map.of("codigo", "500", "unidade", "UN", "quantidade", new BigDecimal("12.000")),
                Map.of("codigo", "250", "unidade", "KG", "quantidade", new BigDecimal("45.250"))
        ));

        // 1. Tentativa trocando as quantidades entre a 1ª e a 2ª ocorrência do código 250 -> DEVE REJEITAR
        SalvarRemessaDTO dtoOcorrenciasTrocadas = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("45.250"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("12.000"), "UN"),
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("80.500"), "KG")
                )
        );

        ResponseStatusException exTroca = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoOcorrenciasTrocadas, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exTroca.getStatusCode());
        assertTrue(exTroca.getReason().contains("ocorrência 1"));

        // 2. Tentativa enviando as ocorrências na ordem e quantidades exatas -> DEVE SALVAR COM SUCESSO
        SalvarRemessaDTO dtoCorreto = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("80.500"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("12.000"), "UN"),
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("45.250"), "KG")
                )
        );

        Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dtoCorreto, SESSAO_ADMIN_1);
        assertEquals(3, salvo.get("total_itens"));
        assertEquals(3, dbTransacional.itensCommitados.size());
        assertEquals(new BigDecimal("80.500"), dbTransacional.itensCommitados.get(0).get("quantidade"));
        assertEquals(new BigDecimal("45.250"), dbTransacional.itensCommitados.get(2).get("quantidade"));
    }

    @Test
    @DisplayName("Rejeita prévia expirada após o limite de 30 minutos")
    void deveRejeitarPreviaExpirada() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));

        // Avança o relógio em 30 minutos e 1 segundo
        relogioTeste.advance(Duration.ofMinutes(30).plusSeconds(1));

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("expirou"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Invalida a prévia automaticamente quando a sessão HTTP do administrador termina")
    void deveInvalidarPreviaQuandoSessaoTerminar() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));
        HttpSessionBindingListener guard = gerenciadorPrevia.criarSessionGuard(SESSAO_ADMIN_1);

        // Simula o encerramento/invalidação da HttpSession pelo container
        guard.valueUnbound((HttpSessionBindingEvent) null);

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("não encontrada"));
    }

    @Test
    @DisplayName("Rejeita tentativa de utilizar prévia pertencente a outra sessão")
    void deveRejeitarPreviaDeOutraSessao() {
        String previaIdSessao1 = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaIdSessao1,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_2)
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertTrue(ex.getReason().contains("pertence a outra sessão"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Rejeita prévia inexistente ou identificador ausente")
    void deveRejeitarPreviaInexistenteOuAusente() {
        SalvarRemessaDTO dtoInexistente = new SalvarRemessaDTO(
                "id-previa-inexistente-999999",
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exInexistente = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoInexistente, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exInexistente.getStatusCode());
        assertTrue(exInexistente.getReason().contains("não encontrada"));

        SalvarRemessaDTO dtoSemPreviaId = new SalvarRemessaDTO(
                null,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exSemPrevia = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSemPreviaId, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exSemPrevia.getStatusCode());
    }

    @Test
    @DisplayName("Rejeita reutilização de prévia que já foi consumida em salvamento bem-sucedido")
    void deveRejeitarReutilizacaoDePreviaConsumida() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));

        SalvarRemessaDTO primeiroSalvamento = new SalvarRemessaDTO(
                previaId,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        remessaServiceTransacional.salvarRemessa(primeiroSalvamento, SESSAO_ADMIN_1);
        assertEquals(1, dbTransacional.remessasCommitadas.size());

        // Tenta reutilizar o mesmo previaId para salvar outra remessa
        SalvarRemessaDTO segundoSalvamentoComMesmaPrevia = new SalvarRemessaDTO(
                previaId,
                "0058335",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exReuso = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(segundoSalvamentoComMesmaPrevia, SESSAO_ADMIN_1)
        );

        assertEquals(HttpStatus.CONFLICT, exReuso.getStatusCode());
        assertTrue(exReuso.getReason().contains("já foi consumida"));
        assertEquals(1, dbTransacional.remessasCommitadas.size());
    }

    @Test
    @DisplayName("Permite cadastrar produto ausente após gerar a prévia e salvar consultando o catálogo atualizado")
    void devePermitirCadastroDeProdutoAposGerarPrevia() {
        // 1. No momento da análise do PDF, o produto de código "777" NÃO existe no catálogo
        PreviaRemessaService previaService = new PreviaRemessaService(
                new PdfRemessaService(),
                new InterpretadorRemessaService(),
                criarProdutoRepositoryVazio(),
                new ExtratorDescricaoCoordenadasService(),
                gerenciadorPrevia
        );

        List<Map<String, Object>> itensExtraidosDoPdf = List.of(
                Map.of("codigo", "777", "unidade", "KG", "quantidade", new BigDecimal("55.500"), "descricao", "QUEIJO PRATO")
        );

        List<PreviaItemRemessaDTO> previaGerada = previaService.conciliarERegistrarPrevia(
                itensExtraidosDoPdf,
                Collections.emptyList(),
                SESSAO_ADMIN_1
        );

        assertEquals(1, previaGerada.size());
        assertEquals(StatusCorrespondencia.NAO_CADASTRADO, previaGerada.get(0).getStatus());
        assertNull(previaGerada.get(0).getProdutoId());
        String previaId = previaGerada.get(0).getPreviaId();
        assertNotNull(previaId);

        // 2. Durante a conciliação, o administrador cadastra o produto "777" no banco (recebendo ID 42)
        dbTransacional.cadastrarProduto(42L, "Queijo Prato Laticínios", "777", "KG");

        // 3. O administrador salva a remessa usando a prévia gerada anteriormente e o novo produtoId = 42
        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "0058390",
                LocalDate.of(2026, 11, 18),
                "Laticínios Alto Alegre",
                null,
                List.of(new SalvarItemRemessaDTO("777", 42L, new BigDecimal("55.500"), "KG"))
        );

        Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1);

        assertNotNull(salvo);
        assertEquals(1L, salvo.get("id"));
        assertEquals(1, dbTransacional.itensCommitados.size());
        assertEquals(42L, dbTransacional.itensCommitados.get(0).get("produto_id"));
        assertEquals(new BigDecimal("55.500"), dbTransacional.itensCommitados.get(0).get("quantidade"));
    }

    @Test
    @DisplayName("Bloqueia tentativas simultâneas concorrentes de consumo da mesma prévia")
    void deveBloquearTentativasSimultaneasDeConsumo() throws Exception {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("30.000"));

        CountDownLatch barreiraLargada = new CountDownLatch(1);
        CountDownLatch conclusao = new CountDownLatch(2);
        AtomicInteger sucessos = new AtomicInteger(0);
        AtomicInteger conflitos = new AtomicInteger(0);

        // Atraso curto na inserção do banco para garantir sobreposição real das duas requisições
        dbTransacional.atrasoMsNoInsertCabecalho = 80L;

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int t = 1; t <= 2; t++) {
                final String numeroNf = "005840" + t;
                pool.submit(() -> {
                    try {
                        barreiraLargada.await(5, TimeUnit.SECONDS);
                        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                                previaId,
                                numeroNf,
                                LocalDate.of(2026, 11, 18),
                                "Fornecedor",
                                null,
                                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("30.000"), "KG"))
                        );
                        remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);
                        sucessos.incrementAndGet();
                    } catch (ResponseStatusException ex) {
                        if (ex.getStatusCode() == HttpStatus.CONFLICT) {
                            conflitos.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        conclusao.countDown();
                    }
                });
            }

            barreiraLargada.countDown();
            assertTrue(conclusao.await(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
            dbTransacional.atrasoMsNoInsertCabecalho = 0L;
        }

        assertEquals(1, sucessos.get(), "Exatamente uma requisição concorrente deve ter sucesso");
        assertEquals(1, conflitos.get(), "A segunda requisição simultânea deve receber 409 CONFLICT");
        assertEquals(1, dbTransacional.remessasCommitadas.size(), "Somente uma remessa deve ser persistida");
    }

    @Test
    @DisplayName("Não perde a prévia em caso de falha transacional/rollback, permitindo recuperação e salvamento posterior")
    void devePreservarPreviaQuandoOcorrerFalhaTransacionalERecuperarComSucesso() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        // 1ª tentativa: falha no banco durante a inserção do 2º item -> causa ROLLBACK completo
        dbTransacional.falharNaInsercaoDoItemIndice = 2;

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058340",
                LocalDate.of(2026, 11, 18),
                "Laticínios Alto Alegre",
                "Teste de recuperação após rollback",
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.400"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN")
                )
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );

        // Verifica que o rollback real do banco ocorreu e nada foi commitado
        assertTrue(dbTransacional.cabecalhoInseridoAntesDoRollback);
        assertTrue(dbTransacional.primeiroItemInseridoAntesDoRollback);
        assertEquals(0, dbTransacional.commitCount);
        assertEquals(1, dbTransacional.rollbackCount);
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
        assertTrue(dbTransacional.itensCommitados.isEmpty());

        // 2ª tentativa (após normalização do banco): a MESMA prévia permanece válida e permite o salvamento!
        dbTransacional.falharNaInsercaoDoItemIndice = null;

        Map<String, Object> resultadoRecuperado = remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);

        assertNotNull(resultadoRecuperado);
        assertEquals("0058340", resultadoRecuperado.get("numero"));
        assertEquals(1, dbTransacional.commitCount);
        assertEquals(1, dbTransacional.remessasCommitadas.size());
        assertEquals(2, dbTransacional.itensCommitados.size());

        // 3ª tentativa: agora que o commit teve sucesso, a prévia está definitivamente CONSUMIDA
        assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );
    }

    @Test
    @DisplayName("Define status PENDENTE e mantém lote e validade nulos ignorando valores externos")
    void deveForcarStatusPendenteELoteValidadeNulos() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("50.000"));

        SalvarItemRemessaDTO itemTentandoInjetarLoteValidade = new SalvarItemRemessaDTO(
                "250", 5L, new BigDecimal("50.000"), "KG"
        ) {
            @Override
            public String getLote() {
                return "LOTE-MALICIOSO";
            }

            @Override
            public LocalDate getValidade() {
                return LocalDate.of(2030, 1, 1);
            }
        };

        SalvarRemessaDTO dtoTentandoInjetarStatus = new SalvarRemessaDTO(
                previaId,
                "0058335",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(itemTentandoInjetarLoteValidade)
        ) {
            @Override
            public String getStatus() {
                return "FINALIZADA";
            }
        };

        remessaServiceTransacional.salvarRemessa(dtoTentandoInjetarStatus, SESSAO_ADMIN_1);

        Map<String, Object> cabecalhoGravado = dbTransacional.remessasCommitadas.get(0);
        assertEquals("PENDENTE", cabecalhoGravado.get("status"));

        Map<String, Object> itemGravado = dbTransacional.itensCommitados.get(0);
        assertNull(itemGravado.get("lote"));
        assertNull(itemGravado.get("validade"));
    }

    @Test
    @DisplayName("Rejeita produtoId inexistente, produtoId de outro código ou unidade divergente no banco")
    void deveValidarProdutoIdContraCatalogoNoBanco() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));

        // 1. ProdutoId 999 não existe no banco
        SalvarRemessaDTO dtoProdInexistente = new SalvarRemessaDTO(
                previaId,
                "0058336",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 999L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exInexistente = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoProdInexistente, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exInexistente.getStatusCode());
        assertTrue(exInexistente.getReason().contains("não existe no catálogo"));

        // 2. ProdutoId 16 existe no banco, mas pertence ao código "500" e não ao código "250" da prévia
        SalvarRemessaDTO dtoProdIdTrocado = new SalvarRemessaDTO(
                previaId,
                "0058336",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 16L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exCodigoBancoDivergente = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoProdIdTrocado, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exCodigoBancoDivergente.getStatusCode());
        assertTrue(exCodigoBancoDivergente.getReason().contains("diverge do código cadastrado para o produto ID 16"));

        // 3. Produto no banco cadastrado com unidade incompatível com a unidade da prévia
        dbTransacional.cadastrarProduto(88L, "Produto Unidade Divergente", "250", "UN");
        SalvarRemessaDTO dtoUnidadeBancoDivergente = new SalvarRemessaDTO(
                previaId,
                "0058336",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 88L, new BigDecimal("10.000"), "KG"))
        );

        ResponseStatusException exUnidadeBanco = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoUnidadeBancoDivergente, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exUnidadeBanco.getStatusCode());
        assertTrue(exUnidadeBanco.getReason().contains("incompatível com a unidade cadastrada"));
    }

    @Test
    @DisplayName("Rejeita número de remessa duplicado na verificação prévia e em violação UNIQUE concorrente")
    void deveRejeitarNumeroRemessaDuplicadoETratarViolacaoUnique() {
        String previa1 = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));
        SalvarRemessaDTO primeira = new SalvarRemessaDTO(
                previa1,
                "0058334",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );
        remessaServiceTransacional.salvarRemessa(primeira, SESSAO_ADMIN_1);
        assertEquals(1, dbTransacional.remessasCommitadas.size());

        // 1. Duplicidade detectada antes do INSERT
        String previa2 = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("20.000"));
        SalvarRemessaDTO duplicadaPreCheck = new SalvarRemessaDTO(
                previa2,
                "  0058334  ",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("20.000"), "KG"))
        );

        ResponseStatusException exPreCheck = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(duplicadaPreCheck, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exPreCheck.getStatusCode());

        // 2. Violação concorrente da constraint UNIQUE no momento do INSERT no MySQL (código 1062)
        dbTransacional.simularConcorrenciaUniqueNoInsert = true;
        SalvarRemessaDTO concorrente = new SalvarRemessaDTO(
                previa2,
                "0059999",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("20.000"), "KG"))
        );

        ResponseStatusException exConcorrente = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(concorrente, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exConcorrente.getStatusCode());
        dbTransacional.simularConcorrenciaUniqueNoInsert = false;

        // 3. Outro erro de integridade não-UNIQUE não é mascarado como 409 CONFLICT
        dbTransacional.simularErroIntegridadeNaoUniqueNoCabecalho = true;
        assertThrows(
                DataIntegrityViolationException.class,
                () -> remessaServiceTransacional.salvarRemessa(concorrente, SESSAO_ADMIN_1)
        );
        dbTransacional.simularErroIntegridadeNaoUniqueNoCabecalho = false;
    }

    @Test
    @DisplayName("Garante que nenhuma operação de escrita ocorre nas tabelas de estoque ou lotes")
    void deveGarantirNenhumaEscritaNoEstoque() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058341",
                LocalDate.of(2026, 11, 18),
                "Laticínios Alto Alegre",
                null,
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.400"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN")
                )
        );

        remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);

        assertEquals(0, dbTransacional.escritasEstoqueDetectadas);
        for (String sql : dbTransacional.sqlsExecutados) {
            String sqlUpper = sql.toUpperCase();
            assertFalse(sqlUpper.contains("ESTOQUE"), () -> "SQL não deveria tocar em estoque: " + sql);
            assertFalse(sqlUpper.contains("MOVIMENTAC"), () -> "SQL não deveria tocar em movimentações: " + sql);
            assertFalse(sqlUpper.contains("LOTES_REMESSA"), () -> "SQL não deveria tocar em lotes_remessa: " + sql);
            assertFalse(sqlUpper.contains("UPDATE PRODUTOS"), () -> "SQL não deveria alterar saldo em produtos: " + sql);
        }
    }

    // =========================================================================
    // TESTES DE CONCORRÊNCIA E CICLO DE VIDA DE RESERVAS DE PRÉVIAS (FASE 4.7B)
    // =========================================================================

    @Test
    @DisplayName("Bloqueia segunda tentativa após mais de 2 minutos quando a primeira transação ainda está ativa")
    void naoDevePermitirAssumirPreviaEmProcessamentoMesmoAposMaisDeDoisMinutos() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("40.000"));

        SalvarRemessaDTO dtoPrimeira = new SalvarRemessaDTO(
                previaId,
                "0058501",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("40.000"), "KG"))
        );

        SalvarRemessaDTO dtoSegunda = new SalvarRemessaDTO(
                previaId,
                "0058502",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("40.000"), "KG"))
        );

        AtomicInteger conflitosAposDoisMinutos = new AtomicInteger(0);

        // Enquanto a 1ª transação está ativa no banco, avança o relógio controlado em 5 minutos (> 2 min)
        // e tenta uma 2ª requisição com a mesma prévia
        dbTransacional.acaoDuranteInsertCabecalho = () -> {
            String reservaAtivaAntes = gerenciadorPrevia.obterReservaIdAtiva(previaId);
            assertNotNull(reservaAtivaAntes);
            assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));

            relogioTeste.advance(Duration.ofMinutes(5));

            ResponseStatusException exConflito = assertThrows(
                    ResponseStatusException.class,
                    () -> gerenciadorPrevia.reservarEValidarPrevia(dtoSegunda, SESSAO_ADMIN_1)
            );
            assertEquals(HttpStatus.CONFLICT, exConflito.getStatusCode());
            assertTrue(exConflito.getReason().contains("já está sendo processada"));
            conflitosAposDoisMinutos.incrementAndGet();

            // A reserva original deve permanecer intacta
            assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));
            assertEquals(reservaAtivaAntes, gerenciadorPrevia.obterReservaIdAtiva(previaId));
        };

        try {
            Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dtoPrimeira, SESSAO_ADMIN_1);
            assertNotNull(salvo);
            assertEquals("0058501", salvo.get("numero"));
        } finally {
            dbTransacional.acaoDuranteInsertCabecalho = null;
        }

        assertEquals(1, conflitosAposDoisMinutos.get());
        assertEquals(1, dbTransacional.remessasCommitadas.size());
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertNull(gerenciadorPrevia.obterReservaIdAtiva(previaId));
    }

    @Test
    @DisplayName("Impede que callback antigo libere uma reserva posterior ativa")
    void callbackAntigoNaoDeveLiberarReservaPosterior() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("25.000"));
        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058510",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("25.000"), "KG"))
        );

        // 1ª tentativa: reserva e libera legitimamente (simulando rollback da tentativa 1)
        ReservaPrevia reserva1 = gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1);
        assertNotNull(reserva1.reservaId());
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertTrue(gerenciadorPrevia.liberarReserva(previaId, reserva1.reservaId()));
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // 2ª tentativa: adquire nova reserva com identificador distinto
        ReservaPrevia reserva2 = gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1);
        assertNotNull(reserva2.reservaId());
        assertNotEquals(reserva1.reservaId(), reserva2.reservaId());
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertEquals(reserva2.reservaId(), gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // Callback atrasado/duplicado da 1ª tentativa tenta liberar a prévia enquanto a 2ª está ativa
        boolean liberouIndevidamente = gerenciadorPrevia.liberarReserva(previaId, reserva1.reservaId());
        assertFalse(liberouIndevidamente, "Callback com reservaId antigo jamais deve liberar reserva posterior");
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertEquals(reserva2.reservaId(), gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // Outra requisição concorrente continua bloqueada com 409 CONFLICT
        ResponseStatusException exConcorrente = assertThrows(
                ResponseStatusException.class,
                () -> gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exConcorrente.getStatusCode());

        // A 2ª tentativa consegue confirmar seu consumo normalmente
        assertTrue(gerenciadorPrevia.confirmarConsumoDefinitivo(previaId, reserva2.reservaId()));
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));
    }

    @Test
    @DisplayName("Impede que callback antigo marque como consumida ou bloqueie uma reserva posterior")
    void callbackAntigoNaoDeveConsumirReservaPosterior() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("25.000"));
        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058511",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("25.000"), "KG"))
        );

        // 1ª tentativa adquire reserva1 e faz rollback
        ReservaPrevia reserva1 = gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1);
        assertTrue(gerenciadorPrevia.liberarReserva(previaId, reserva1.reservaId()));
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // Enquanto está DISPONIVEL, callback antigo da reserva1 tenta consumir -> deve falhar
        assertFalse(gerenciadorPrevia.confirmarConsumoDefinitivo(previaId, reserva1.reservaId()));
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // 2ª tentativa adquire reserva2
        ReservaPrevia reserva2 = gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1);
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // Callback antigo da reserva1 tenta consumir ou bloquear enquanto reserva2 está ativa -> deve falhar
        assertFalse(gerenciadorPrevia.confirmarConsumoDefinitivo(previaId, reserva1.reservaId()));
        assertFalse(gerenciadorPrevia.bloquearPorResultadoTransacionalDesconhecido(previaId, reserva1.reservaId()));
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertEquals(reserva2.reservaId(), gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // Reserva2 finaliza com sucesso
        assertTrue(gerenciadorPrevia.confirmarConsumoDefinitivo(previaId, reserva2.reservaId()));
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));
    }

    @Test
    @DisplayName("Impede remoção automática por expiração enquanto a prévia está EM_PROCESSAMENTO e aplica consumo no commit")
    void naoDeveRemoverPreviaPorExpiracaoEnquantoEstiverEmProcessamentoEAplicarConsumoNoCommit() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("60.000"));

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058520",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("60.000"), "KG"))
        );

        // Avança 20 minutos antes de iniciar o salvamento
        relogioTeste.advance(Duration.ofMinutes(20));

        dbTransacional.acaoDuranteInsertCabecalho = () -> {
            // Durante a transação ativa, o relógio ultrapassa os 30 minutos de expiração (total: 35 min)
            relogioTeste.advance(Duration.ofMinutes(15));

            // Ao registrar uma outra prévia qualquer, limparPreviasExpiradas() é executado
            String outraPrevia = registrarPreviaUmItem(SESSAO_ADMIN_1, "500", "UN", new BigDecimal("10.000"));
            assertNotNull(outraPrevia);

            // A prévia EM_PROCESSAMENTO não pode ter sido removida!
            assertTrue(gerenciadorPrevia.contemPreviaRegistrada(previaId));
            assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorPrevia.obterEstadoPrevia(previaId));

            // Tentativa concorrente durante a transação continua recebendo 409 CONFLICT (e não removendo a prévia)
            ResponseStatusException exConcorrente = assertThrows(
                    ResponseStatusException.class,
                    () -> gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1)
            );
            assertEquals(HttpStatus.CONFLICT, exConcorrente.getStatusCode());
            assertTrue(gerenciadorPrevia.contemPreviaRegistrada(previaId));
        };

        try {
            Map<String, Object> resultado = remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);
            assertNotNull(resultado);
            assertEquals("0058520", resultado.get("numero"));
        } finally {
            dbTransacional.acaoDuranteInsertCabecalho = null;
        }

        // Após o commit, a prévia deve estar CONSUMIDA e rejeitar reutilização com 409 CONFLICT
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));

        SalvarRemessaDTO dtoReuso = new SalvarRemessaDTO(
                previaId,
                "0058521",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("60.000"), "KG"))
        );
        ResponseStatusException exReuso = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoReuso, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exReuso.getStatusCode());
        assertTrue(exReuso.getReason().contains("já foi consumida"));
    }

    @Test
    @DisplayName("Trata rollback antes da expiração (liberando para reuso) e depois da expiração (rejeitando como expirada)")
    void deveTratarCorretamenteRollbackAntesEDepoisDaExpiracao() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058530",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.400"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN")
                )
        );

        // 1. Rollback ANTES da expiração (t = 10 minutos < 30 minutos)
        relogioTeste.advance(Duration.ofMinutes(10));
        dbTransacional.falharNaInsercaoDoItemIndice = 2;

        assertThrows(
                DataIntegrityViolationException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertNull(gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // 2. Rollback DEPOIS da expiração (transação inicia em t = 25m, relógio avança para t = 35m durante a transação e ocorre rollback)
        relogioTeste.advance(Duration.ofMinutes(15)); // t = 25 min
        dbTransacional.acaoDuranteInsertCabecalho = () -> {
            relogioTeste.advance(Duration.ofMinutes(10)); // t = 35 min (> 30 min)
        };

        try {
            assertThrows(
                    DataIntegrityViolationException.class,
                    () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
            );
        } finally {
            dbTransacional.acaoDuranteInsertCabecalho = null;
            dbTransacional.falharNaInsercaoDoItemIndice = null;
        }

        // Após o rollback ocorrido depois do prazo de 30 minutos, a prévia deve estar EXPIRADA
        assertEquals(EstadoPrevia.EXPIRADA, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertNull(gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // Nova tentativa após o rollback pós-expiração deve ser rejeitada com 400 BAD_REQUEST (expirada)
        ResponseStatusException exExpirada = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exExpirada.getStatusCode());
        assertTrue(exExpirada.getReason().contains("expirou"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Libera apenas a reserva da tentativa atual quando ocorre exceção antes do registro do callback transacional")
    void deveLiberarApenasReservaDaTentativaAtualQuandoOcorrerExcecaoAntesDoRegistroDoCallback() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("15.000"));
        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058540",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("15.000"), "KG"))
        );

        AtomicInteger falhasRegistro = new AtomicInteger(0);
        List<String> reservasCapturadas = new ArrayList<>();

        GerenciadorPreviaAutenticadaService gerenciadorComFalhaNoRegistro =
                new GerenciadorPreviaAutenticadaService(relogioTeste, GerenciadorPreviaAutenticadaService.EXPIRACAO_PADRAO) {
                    @Override
                    public boolean registrarSincronizacaoTransacional(String idPrevia, String idReserva) {
                        reservasCapturadas.add(idReserva);
                        if (falhasRegistro.incrementAndGet() == 1) {
                            throw new IllegalStateException("Falha simulada antes de registrar TransactionSynchronization");
                        }
                        return super.registrarSincronizacaoTransacional(idPrevia, idReserva);
                    }
                };

        String previaNoGerenciadorCustom = gerenciadorComFalhaNoRegistro.registrarPrevia(
                SESSAO_ADMIN_1,
                List.of(Map.of("codigo", "250", "unidade", "KG", "quantidade", new BigDecimal("15.000")))
        );

        SalvarRemessaDTO dtoCustom = new SalvarRemessaDTO(
                previaNoGerenciadorCustom,
                "0058540",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("15.000"), "KG"))
        );

        RemessaService serviceSemProxyTransacional = new RemessaService(
                new JdbcTemplate(dbTransacional.createDataSource()),
                gerenciadorComFalhaNoRegistro
        );

        // 1ª execução: falha ao registrar sincronização -> finally libera a reserva da 1ª tentativa
        assertThrows(
                IllegalStateException.class,
                () -> serviceSemProxyTransacional.salvarRemessa(dtoCustom, SESSAO_ADMIN_1)
        );
        assertEquals(1, reservasCapturadas.size());
        String reservaTentativa1 = reservasCapturadas.get(0);
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorComFalhaNoRegistro.obterEstadoPrevia(previaNoGerenciadorCustom));
        assertNull(gerenciadorComFalhaNoRegistro.obterReservaIdAtiva(previaNoGerenciadorCustom));

        // 2ª tentativa: adquire nova reserva; tentativa de liberar com o token da 1ª tentativa é ignorada
        ReservaPrevia reservaTentativa2 = gerenciadorComFalhaNoRegistro.reservarEValidarPrevia(dtoCustom, SESSAO_ADMIN_1);
        assertNotEquals(reservaTentativa1, reservaTentativa2.reservaId());
        assertFalse(gerenciadorComFalhaNoRegistro.liberarReserva(previaNoGerenciadorCustom, reservaTentativa1));
        assertEquals(EstadoPrevia.EM_PROCESSAMENTO, gerenciadorComFalhaNoRegistro.obterEstadoPrevia(previaNoGerenciadorCustom));
        assertTrue(gerenciadorComFalhaNoRegistro.liberarReserva(previaNoGerenciadorCustom, reservaTentativa2.reservaId()));

        // E a 3ª tentativa salva normalmente
        Map<String, Object> salvo = serviceSemProxyTransacional.salvarRemessa(dtoCustom, SESSAO_ADMIN_1);
        assertNotNull(salvo);
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorComFalhaNoRegistro.obterEstadoPrevia(previaNoGerenciadorCustom));
    }

    @Test
    @DisplayName("Não libera nem consome a reserva prematuramente no bloco finally antes do rollback ou commit físico da transação")
    void naoDeveLiberarReservaPrematuramenteNoFinallyAntesDoEncerramentoEfetivoDaTransacao() {
        String previaId = registrarPreviaPadraoDoisItens(SESSAO_ADMIN_1);

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058550",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("250", 5L, new BigDecimal("1222.400"), "KG"),
                        new SalvarItemRemessaDTO("500", 16L, new BigDecimal("96.125"), "UN")
                )
        );

        // 1. Verifica durante o ROLLBACK físico (que ocorre APÓS o bloco finally de salvarRemessa):
        //    o estado ainda DEVE ser EM_PROCESSAMENTO!
        List<EstadoPrevia> estadoDuranteRollbackFisico = new ArrayList<>();
        List<String> reservaDuranteRollbackFisico = new ArrayList<>();

        dbTransacional.falharNaInsercaoDoItemIndice = 2;
        dbTransacional.acaoDuranteRollback = () -> {
            estadoDuranteRollbackFisico.add(gerenciadorPrevia.obterEstadoPrevia(previaId));
            reservaDuranteRollbackFisico.add(gerenciadorPrevia.obterReservaIdAtiva(previaId));
        };

        try {
            assertThrows(
                    DataIntegrityViolationException.class,
                    () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
            );
        } finally {
            dbTransacional.acaoDuranteRollback = null;
            dbTransacional.falharNaInsercaoDoItemIndice = null;
        }

        assertEquals(1, estadoDuranteRollbackFisico.size());
        assertEquals(
                EstadoPrevia.EM_PROCESSAMENTO,
                estadoDuranteRollbackFisico.get(0),
                "O bloco finally NÃO pode liberar a reserva antes da conclusão do rollback físico da transação"
        );
        assertNotNull(reservaDuranteRollbackFisico.get(0));

        // Somente após o término do rollback físico e execução do afterCompletion a prévia volta a DISPONIVEL
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertNull(gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // 2. Verifica durante o COMMIT físico (que também ocorre APÓS o bloco finally de salvarRemessa):
        //    o estado ainda DEVE ser EM_PROCESSAMENTO até o commit concluir!
        List<EstadoPrevia> estadoDuranteCommitFisico = new ArrayList<>();
        dbTransacional.acaoDuranteCommit = () -> {
            estadoDuranteCommitFisico.add(gerenciadorPrevia.obterEstadoPrevia(previaId));
        };

        try {
            remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1);
        } finally {
            dbTransacional.acaoDuranteCommit = null;
        }

        assertEquals(1, estadoDuranteCommitFisico.size());
        assertEquals(
                EstadoPrevia.EM_PROCESSAMENTO,
                estadoDuranteCommitFisico.get(0),
                "A reserva deve permanecer EM_PROCESSAMENTO durante o commit físico até o afterCompletion"
        );
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));
    }

    @Test
    @DisplayName("Bloqueia prévia sem liberar automaticamente quando o resultado da transação é STATUS_UNKNOWN")
    void naoDeveLiberarAutomaticamentePreviaQuandoResultadoTransacionalForDesconhecido() {
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "250", "KG", new BigDecimal("10.000"));
        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "0058560",
                LocalDate.of(2026, 11, 18),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("250", 5L, new BigDecimal("10.000"), "KG"))
        );

        ReservaPrevia reserva = gerenciadorPrevia.reservarEValidarPrevia(dto, SESSAO_ADMIN_1);

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertTrue(gerenciadorPrevia.registrarSincronizacaoTransacional(previaId, reserva.reservaId()));
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, syncs.size());

            // Simula término da transação com resultado desconhecido (STATUS_UNKNOWN)
            syncs.get(0).afterCompletion(TransactionSynchronization.STATUS_UNKNOWN);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertEquals(EstadoPrevia.RESULTADO_DESCONHECIDO, gerenciadorPrevia.obterEstadoPrevia(previaId));
        assertNull(gerenciadorPrevia.obterReservaIdAtiva(previaId));

        // Nova tentativa de gravação com a mesma prévia deve ser bloqueada com 409 CONFLICT
        ResponseStatusException exIncerto = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dto, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exIncerto.getStatusCode());
        assertTrue(exIncerto.getReason().contains("indeterminado"));
    }

    // =========================================================================
    // TESTES DA FASE 4.9B — RESOLUÇÃO AUDITÁVEL DE DIVERGÊNCIA DE UNIDADE
    // =========================================================================

    @Test
    @DisplayName("Fase 4.9B: Resolve divergência do caso real 5080 (360 UN -> 360 KG) sem conversão matemática e persiste trilha completa")
    void deveResolverDivergenciaUnidadeSemConversaoMatematicaEPersistirAuditoria() {
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");

        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_ADMIN_1, List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000"))
        ));

        // 1. Antes da resolução, tentar salvar deve falhar por divergência de unidade
        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "0058901",
                LocalDate.of(2026, 11, 26),
                "Laticínios Alto Alegre",
                "Conferência manual item 5080",
                List.of(new SalvarItemRemessaDTO("5080", 20L, new BigDecimal("360.000"), "UN"))
        );

        ResponseStatusException exSemResolucao = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exSemResolucao.getStatusCode());
        assertTrue(exSemResolucao.getReason().contains("incompatível com a unidade cadastrada"));

        // 2. Registra resolução manual e auditável para a ordem 1
        String justificativa = "Fornecedor emitiu NF com unidade UN, porém a quantidade 360.000 refere-se a KG conferidos no recebimento.";
        ResolverDivergenciaUnidadeDTO dtoResolucao = new ResolverDivergenciaUnidadeDTO(
                20L,
                "5080",
                justificativa,
                true
        );

        Map<String, Object> resResolucao = remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                dtoResolucao,
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );

        assertEquals("DIVERGENCIA_RESOLVIDA", resResolucao.get("status"));
        assertEquals(true, resResolucao.get("divergenciaResolvida"));
        assertEquals("UN", resResolucao.get("unidadePdf"));
        assertEquals("KG", resResolucao.get("unidadeInternaAdotada"));
        assertEquals(0, new BigDecimal("360.000").compareTo((BigDecimal) resResolucao.get("quantidade")));
        assertEquals("admin@diforcci.com", resResolucao.get("divergenciaResolvidaPor"));

        // 3. Salva a remessa após resolução
        Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1);
        assertNotNull(salvo.get("id"));
        assertEquals("PENDENTE", salvo.get("status"));
        assertEquals(1L, salvo.get("divergencias_resolvidas"));

        // 4. Verifica todos os campos persistidos em itens_remessa e o uso de SELECT ... FOR UPDATE
        assertTrue(
                dbTransacional.sqlsExecutados.stream().anyMatch(s -> s.toUpperCase().contains("FOR UPDATE")),
                "Deve utilizar SELECT ... FOR UPDATE ao validar produtos no catálogo durante o salvamento"
        );
        assertEquals(1, dbTransacional.itensCommitados.size());
        Map<String, Object> itemGravado = dbTransacional.itensCommitados.get(0);
        assertEquals(20L, itemGravado.get("produto_id"));
        assertEquals("5080", itemGravado.get("codigo_fabrica_original_nf"));
        assertEquals(1, itemGravado.get("ordem_item_nf"));
        assertEquals(1, itemGravado.get("ocorrencia_codigo_nf"));
        assertEquals(0, new BigDecimal("360.000").compareTo((BigDecimal) itemGravado.get("quantidade")));
        assertEquals("KG", itemGravado.get("unidade"));
        assertEquals("UN", itemGravado.get("unidade_original_nf"));
        assertEquals(1, itemGravado.get("divergencia_resolvida"));
        assertEquals(justificativa, itemGravado.get("justificativa_divergencia"));
        assertEquals("admin@diforcci.com", itemGravado.get("divergencia_resolvida_por"));
        assertNotNull(itemGravado.get("data_resolucao_divergencia"));
    }

    @Test
    @DisplayName("Fase 4.9B: Vincula resolução individualmente por ocorrência quando há códigos repetidos na mesma nota")
    void deveVincularResolucaoPorOcorrenciaIndividualParaCodigosRepetidos() {
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");

        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_ADMIN_1, List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000")),
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("140.000"))
        ));

        // Resolve apenas a 1ª ocorrência (ordem 1)
        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(20L, "5080", "Conferida 1ª ocorrência de 360 KG na nota fiscal.", true),
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );

        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "0058902",
                LocalDate.of(2026, 11, 26),
                "Fornecedor",
                null,
                List.of(
                        new SalvarItemRemessaDTO("5080", 20L, new BigDecimal("360.000"), "UN"),
                        new SalvarItemRemessaDTO("5080", 20L, new BigDecimal("140.000"), "UN")
                )
        );

        // O salvamento deve falhar porque a 2ª ocorrência (Item 2) ainda não foi resolvida
        ResponseStatusException exItem2Pendente = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, exItem2Pendente.getStatusCode());
        assertTrue(exItem2Pendente.getReason().contains("Item 2"));

        // Agora resolve a 2ª ocorrência (ordem 2) individualmente
        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                2,
                new ResolverDivergenciaUnidadeDTO(20L, "5080", "Conferida 2ª ocorrência de 140 KG na nota fiscal.", true),
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );

        Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1);
        assertEquals(2, salvo.get("total_itens"));
        assertEquals(2L, salvo.get("divergencias_resolvidas"));
        assertEquals(1, dbTransacional.itensCommitados.get(0).get("ocorrencia_codigo_nf"));
        assertEquals(2, dbTransacional.itensCommitados.get(1).get("ocorrencia_codigo_nf"));
    }

    @Test
    @DisplayName("Fase 4.9B: Permite cancelar resolução antes do salvamento, restaurando o bloqueio de divergência")
    void devePermitirCancelarResolucaoAntesDoSalvamento() {
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "5080", "UN", new BigDecimal("360.000"));

        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(20L, "5080", "Resolução inicial que será desfeita pelo admin.", true),
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );
        assertNotNull(gerenciadorPrevia.obterResolucaoDivergencia(previaId, 1));

        // Cancela a resolução
        Map<String, Object> cancelado = remessaServiceTransacional.cancelarResolucaoDivergenciaUnidadePrevia(
                previaId,
                1,
                SESSAO_ADMIN_1
        );
        assertEquals("DIVERGENCIA_UNIDADE", cancelado.get("status"));
        assertEquals(false, cancelado.get("divergenciaResolvida"));
        assertNull(gerenciadorPrevia.obterResolucaoDivergencia(previaId, 1));

        // Tentativa de salvar agora deve ser rejeitada
        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "0058903",
                LocalDate.of(2026, 11, 26),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("5080", 20L, new BigDecimal("360.000"), "UN"))
        );

        assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1)
        );
    }

    @Test
    @DisplayName("Fase 4.9B: Detecta alteração posterior na unidade cadastrada do produto antes da persistência e rejeita com 409")
    void deveDetectarAlteracaoPosteriorNaUnidadeDoCatalogoAntesDoSalvamento() {
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");
        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "5080", "UN", new BigDecimal("360.000"));

        // 1. Admin resolve divergência quando o catálogo estava em KG (UN -> KG)
        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(20L, "5080", "Conferência realizada com catálogo em KG.", true),
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );

        // 2. Antes do salvamento, a unidade do produto 20 no catálogo é alterada para CX
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "CX");

        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "0058904",
                LocalDate.of(2026, 11, 26),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("5080", 20L, new BigDecimal("360.000"), "UN"))
        );

        ResponseStatusException exMudancaCatalogo = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exMudancaCatalogo.getStatusCode());
        assertTrue(exMudancaCatalogo.getReason().contains("alterada no catálogo após a resolução"));
        assertTrue(dbTransacional.remessasCommitadas.isEmpty());
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // 3. Se o catálogo for alterado para UN (igualando a nota fiscal), também exige desfazer a resolução (409)
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "UN");
        ResponseStatusException exIgualouNf = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.CONFLICT, exIgualouNf.getStatusCode());
        assertTrue(exIgualouNf.getReason().contains("não diverge mais da nota fiscal"));
    }

    @Test
    @DisplayName("Fase 4.9B: Rejeita salvamento quando produtoId enviado diverge do produtoId vinculado na resolução")
    void deveRejeitarQuandoProdutoIdEnviadoDivergeDoProdutoIdDaResolucao() {
        dbTransacional.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");
        dbTransacional.cadastrarProduto(21L, "REQUEIJAO DUPLICADO", "5080", "KG");

        String previaId = registrarPreviaUmItem(SESSAO_ADMIN_1, "5080", "UN", new BigDecimal("360.000"));

        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(20L, "5080", "Resolvido para o produtoId 20 oficial.", true),
                SESSAO_ADMIN_1,
                "admin@diforcci.com"
        );

        // Tenta salvar enviando produtoId = 21 em vez de 20
        SalvarRemessaDTO dtoProdutoTrocado = new SalvarRemessaDTO(
                previaId,
                "0058905",
                LocalDate.of(2026, 11, 26),
                "Fornecedor",
                null,
                List.of(new SalvarItemRemessaDTO("5080", 21L, new BigDecimal("360.000"), "UN"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoProdutoTrocado, SESSAO_ADMIN_1)
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("diverge do produtoId vinculado na resolução"));
    }

    // =========================================================================
    // AUXILIARES DE TESTE: RELÓGIO MUTÁVEL, REPOSITÓRIO E BANCO TRANSACIONAL
    // =========================================================================

    private static final class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone;

        MutableClock(Instant initial, ZoneId zone) {
            this.instant = initial;
            this.zone = zone;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private ProdutoRepository criarProdutoRepositoryVazio() {
        return (ProdutoRepository) Proxy.newProxyInstance(
                ProdutoRepository.class.getClassLoader(),
                new Class<?>[]{ProdutoRepository.class},
                (proxy, method, args) -> {
                    if ("findByCodigoFabrica".equals(method.getName())) {
                        return Optional.<Produto>empty();
                    }
                    if ("findByCodigoFabricaIn".equals(method.getName())) {
                        return Collections.<Produto>emptyList();
                    }
                    return null;
                }
        );
    }

    private static class TransactionalInMemoryDatabase {
        final Map<Long, Map<String, Object>> catalogoProdutos = new ConcurrentHashMap<>();
        final List<Map<String, Object>> remessasCommitadas = Collections.synchronizedList(new ArrayList<>());
        final List<Map<String, Object>> itensCommitados = Collections.synchronizedList(new ArrayList<>());
        final List<String> sqlsExecutados = Collections.synchronizedList(new ArrayList<>());

        final ThreadLocal<List<Map<String, Object>>> txRemessas = ThreadLocal.withInitial(ArrayList::new);
        final ThreadLocal<List<Map<String, Object>>> txItens = ThreadLocal.withInitial(ArrayList::new);
        final ThreadLocal<Boolean> autoCommit = ThreadLocal.withInitial(() -> true);
        final ThreadLocal<Integer> contadorInsertItens = ThreadLocal.withInitial(() -> 0);

        final AtomicInteger seqRemessaId = new AtomicInteger(1);
        final AtomicInteger seqItemId = new AtomicInteger(100);
        int commitCount = 0;
        int rollbackCount = 0;

        volatile Integer falharNaInsercaoDoItemIndice = null;
        volatile boolean simularConcorrenciaUniqueNoInsert = false;
        volatile boolean simularErroIntegridadeNaoUniqueNoCabecalho = false;
        volatile long atrasoMsNoInsertCabecalho = 0L;
        volatile Runnable acaoDuranteInsertCabecalho = null;
        volatile Runnable acaoDuranteCommit = null;
        volatile Runnable acaoDuranteRollback = null;

        volatile boolean cabecalhoInseridoAntesDoRollback = false;
        volatile boolean primeiroItemInseridoAntesDoRollback = false;
        volatile boolean usouSetBigDecimalParaQuantidades = false;
        volatile boolean usouSetDoubleEmQualquerParametro = false;
        int escritasEstoqueDetectadas = 0;

        void cadastrarProduto(Long id, String nome, String codigoFabrica, String unidade) {
            Map<String, Object> prod = new LinkedHashMap<>();
            prod.put("id", id);
            prod.put("nome", nome);
            prod.put("codigo_fabrica", codigoFabrica);
            prod.put("unidade", unidade);
            catalogoProdutos.put(id, prod);
        }

        DataSource createDataSource() {
            return (DataSource) Proxy.newProxyInstance(
                    DataSource.class.getClassLoader(),
                    new Class<?>[]{DataSource.class},
                    (proxy, method, args) -> {
                        if ("getConnection".equals(method.getName())) {
                            return createConnectionProxy();
                        }
                        if ("unwrap".equals(method.getName())) {
                            return null;
                        }
                        if ("isWrapperFor".equals(method.getName())) {
                            return false;
                        }
                        if ("equals".equals(method.getName())) {
                            return proxy == args[0];
                        }
                        if ("hashCode".equals(method.getName())) {
                            return System.identityHashCode(this);
                        }
                        return null;
                    }
            );
        }

        private Connection createConnectionProxy() {
            DatabaseMetaData metaDataProxy = (DatabaseMetaData) Proxy.newProxyInstance(
                    DatabaseMetaData.class.getClassLoader(),
                    new Class<?>[]{DatabaseMetaData.class},
                    (p, m, a) -> {
                        if ("getDatabaseProductName".equals(m.getName())) return "MySQL";
                        if ("getDatabaseProductVersion".equals(m.getName())) return "8.0";
                        return null;
                    }
            );

            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        switch (name) {
                            case "getAutoCommit":
                                return autoCommit.get();
                            case "setAutoCommit":
                                autoCommit.set((Boolean) args[0]);
                                if (!autoCommit.get()) {
                                    contadorInsertItens.set(0);
                                }
                                return null;
                            case "commit":
                                if (acaoDuranteCommit != null) {
                                    acaoDuranteCommit.run();
                                }
                                synchronized (this) {
                                    commitCount++;
                                    remessasCommitadas.addAll(txRemessas.get());
                                    itensCommitados.addAll(txItens.get());
                                }
                                txRemessas.get().clear();
                                txItens.get().clear();
                                contadorInsertItens.set(0);
                                return null;
                            case "rollback":
                                if (acaoDuranteRollback != null) {
                                    acaoDuranteRollback.run();
                                }
                                synchronized (this) {
                                    rollbackCount++;
                                }
                                txRemessas.get().clear();
                                txItens.get().clear();
                                contadorInsertItens.set(0);
                                return null;
                            case "close":
                                return null;
                            case "isClosed":
                                return false;
                            case "isReadOnly":
                                return false;
                            case "getMetaData":
                                return metaDataProxy;
                            case "prepareStatement":
                                String sql = (String) args[0];
                                return createPreparedStatementProxy(sql);
                            case "equals":
                                return proxy == args[0];
                            case "hashCode":
                                return System.identityHashCode(proxy);
                            default:
                                return null;
                        }
                    }
            );
        }

        private PreparedStatement createPreparedStatementProxy(String sql) {
            sqlsExecutados.add(sql);
            String sqlUpper = sql.toUpperCase();
            if (sqlUpper.contains("ESTOQUE") || sqlUpper.contains("MOVIMENTAC")
                    || sqlUpper.contains("LOTES_REMESSA") || sqlUpper.contains("UPDATE PRODUTOS")) {
                synchronized (this) {
                    escritasEstoqueDetectadas++;
                }
            }

            Map<Integer, Object> params = new HashMap<>();
            List<Map<String, Object>> generatedKeysRows = new ArrayList<>();

            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        switch (name) {
                            case "setString":
                            case "setLong":
                            case "setInt":
                            case "setDate":
                            case "setTimestamp":
                            case "setBoolean":
                            case "setObject":
                                params.put((Integer) args[0], args[1]);
                                return null;
                            case "setBigDecimal":
                                usouSetBigDecimalParaQuantidades = true;
                                params.put((Integer) args[0], args[1]);
                                return null;
                            case "setDouble":
                            case "setFloat":
                                usouSetDoubleEmQualquerParametro = true;
                                params.put((Integer) args[0], args[1]);
                                return null;
                            case "setNull":
                                params.put((Integer) args[0], null);
                                return null;
                            case "executeQuery":
                                return executarConsulta(sql, params);
                            case "executeUpdate":
                                return executarAtualizacao(sql, params, generatedKeysRows);
                            case "getGeneratedKeys":
                                return createResultSetProxy(generatedKeysRows);
                            case "getWarnings":
                                return null;
                            case "close":
                                return null;
                            default:
                                return null;
                        }
                    }
            );
        }

        private ResultSet executarConsulta(String sql, Map<Integer, Object> params) {
            String sqlNorm = sql.toUpperCase();
            if (sqlNorm.contains("SELECT COUNT(*) FROM REMESSAS")) {
                String numero = String.valueOf(params.get(1));
                long count;
                synchronized (this) {
                    count = remessasCommitadas.stream()
                            .filter(r -> numero.equals(r.get("numero")))
                            .count()
                            + txRemessas.get().stream()
                            .filter(r -> numero.equals(r.get("numero")))
                            .count();
                }
                return createResultSetProxy(List.of(Map.of("count", (int) count)));
            }
            if (sqlNorm.contains("FROM PRODUTOS")) {
                Long id = ((Number) params.get(1)).longValue();
                Map<String, Object> prod = catalogoProdutos.get(id);
                if (prod == null) {
                    return createResultSetProxy(Collections.emptyList());
                }
                return createResultSetProxy(List.of(prod));
            }
            return createResultSetProxy(Collections.emptyList());
        }

        private int executarAtualizacao(
                String sql,
                Map<Integer, Object> params,
                List<Map<String, Object>> generatedKeysRows) throws SQLIntegrityConstraintViolationException {

            String sqlNorm = sql.toUpperCase();
            if (sqlNorm.contains("INSERT INTO REMESSAS")) {
                if (acaoDuranteInsertCabecalho != null) {
                    acaoDuranteInsertCabecalho.run();
                }
                if (atrasoMsNoInsertCabecalho > 0) {
                    try {
                        Thread.sleep(atrasoMsNoInsertCabecalho);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (simularErroIntegridadeNaoUniqueNoCabecalho) {
                    throw new SQLIntegrityConstraintViolationException(
                            "Column 'data_recebimento' cannot be null", "23000", 1048
                    );
                }
                String numero = (String) params.get(1);
                boolean jaExiste;
                synchronized (this) {
                    jaExiste = remessasCommitadas.stream().anyMatch(r -> numero.equals(r.get("numero")))
                            || txRemessas.get().stream().anyMatch(r -> numero.equals(r.get("numero")));
                }
                if (simularConcorrenciaUniqueNoInsert || jaExiste) {
                    throw new SQLIntegrityConstraintViolationException(
                            "Duplicate entry '" + numero + "' for key 'remessas.numero'",
                            "23000",
                            1062
                    );
                }

                long novoId = seqRemessaId.getAndIncrement();
                Map<String, Object> novaRemessa = new LinkedHashMap<>();
                novaRemessa.put("id", novoId);
                novaRemessa.put("numero", numero);
                novaRemessa.put("data_recebimento", params.get(2));
                novaRemessa.put("origem", params.get(3));
                novaRemessa.put("observacoes", params.get(4));
                novaRemessa.put("status", params.get(5));

                if (autoCommit.get()) {
                    remessasCommitadas.add(novaRemessa);
                } else {
                    txRemessas.get().add(novaRemessa);
                    cabecalhoInseridoAntesDoRollback = true;
                }

                generatedKeysRows.add(Map.of("GENERATED_KEY", novoId));
                return 1;
            }

            if (sqlNorm.contains("INSERT INTO ITENS_REMESSA")) {
                int indiceAtual = contadorInsertItens.get() + 1;
                contadorInsertItens.set(indiceAtual);

                if (falharNaInsercaoDoItemIndice != null && indiceAtual == falharNaInsercaoDoItemIndice) {
                    throw new SQLIntegrityConstraintViolationException(
                            "Falha de integridade no item " + indiceAtual,
                            "23000",
                            1452
                    );
                }

                long novoItemId = seqItemId.getAndIncrement();
                Map<String, Object> novoItem = new LinkedHashMap<>();
                novoItem.put("id", novoItemId);
                novoItem.put("remessa_id", params.get(1));
                novoItem.put("produto_id", params.get(2));
                if (sqlNorm.contains("CODIGO_FABRICA_ORIGINAL_NF")) {
                    novoItem.put("codigo_fabrica_original_nf", params.get(3));
                    novoItem.put("ordem_item_nf", params.get(4));
                    novoItem.put("ocorrencia_codigo_nf", params.get(5));
                    novoItem.put("quantidade", params.get(6));
                    novoItem.put("unidade", params.get(7));
                    novoItem.put("unidade_original_nf", params.get(8));
                    novoItem.put("divergencia_resolvida", params.get(9));
                    novoItem.put("justificativa_divergencia", params.get(10));
                    novoItem.put("divergencia_resolvida_por", params.get(11));
                    novoItem.put("data_resolucao_divergencia", params.get(12));
                    novoItem.put("lote", params.get(13));
                    novoItem.put("validade", params.get(14));
                } else {
                    novoItem.put("quantidade", params.get(3));
                    novoItem.put("unidade", params.get(4));
                    novoItem.put("lote", params.get(5));
                    novoItem.put("validade", params.get(6));
                }

                if (autoCommit.get()) {
                    itensCommitados.add(novoItem);
                } else {
                    txItens.get().add(novoItem);
                    if (indiceAtual == 1) {
                        primeiroItemInseridoAntesDoRollback = true;
                    }
                }
                return 1;
            }

            return 0;
        }

        private ResultSet createResultSetProxy(List<Map<String, Object>> rows) {
            List<String> columns = rows.isEmpty()
                    ? List.of("col")
                    : new ArrayList<>(rows.get(0).keySet());

            ResultSetMetaData rsMeta = (ResultSetMetaData) Proxy.newProxyInstance(
                    ResultSetMetaData.class.getClassLoader(),
                    new Class<?>[]{ResultSetMetaData.class},
                    (p, m, a) -> {
                        if ("getColumnCount".equals(m.getName())) return columns.size();
                        if ("getColumnLabel".equals(m.getName()) || "getColumnName".equals(m.getName())) {
                            int idx = (Integer) a[0] - 1;
                            return columns.get(idx);
                        }
                        return null;
                    }
            );

            return new ResultSetInvocationHandler(rows, columns, rsMeta).createProxy();
        }
    }

    private static class ResultSetInvocationHandler {
        private final List<Map<String, Object>> rows;
        private final List<String> columns;
        private final ResultSetMetaData rsMeta;
        private int cursor = -1;
        private Object lastValue = null;

        ResultSetInvocationHandler(List<Map<String, Object>> rows, List<String> columns, ResultSetMetaData rsMeta) {
            this.rows = rows;
            this.columns = columns;
            this.rsMeta = rsMeta;
        }

        ResultSet createProxy() {
            return (ResultSet) Proxy.newProxyInstance(
                    ResultSet.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        switch (name) {
                            case "next":
                                cursor++;
                                return cursor < rows.size();
                            case "getMetaData":
                                return rsMeta;
                            case "getObject":
                                if (args[0] instanceof Integer colIdx) {
                                    lastValue = rows.get(cursor).get(columns.get(colIdx - 1));
                                } else if (args[0] instanceof String colName) {
                                    lastValue = rows.get(cursor).get(colName);
                                }
                                return lastValue;
                            case "getInt":
                                lastValue = rows.get(cursor).get(columns.get(((Integer) args[0]) - 1));
                                return lastValue == null ? 0 : ((Number) lastValue).intValue();
                            case "getLong":
                                lastValue = rows.get(cursor).get(columns.get(((Integer) args[0]) - 1));
                                return lastValue == null ? 0L : ((Number) lastValue).longValue();
                            case "getString":
                                if (args[0] instanceof Integer colIdx) {
                                    lastValue = rows.get(cursor).get(columns.get(colIdx - 1));
                                } else {
                                    lastValue = rows.get(cursor).get((String) args[0]);
                                }
                                return lastValue == null ? null : lastValue.toString();
                            case "wasNull":
                                return lastValue == null;
                            case "close":
                                return null;
                            default:
                                return null;
                        }
                    }
            );
        }
    }

    private static class FakeJdbcTemplate extends JdbcTemplate {
        private final Map<Long, Map<String, Object>> remessasPorId = new HashMap<>();
        private final Map<Long, List<Map<String, Object>>> itensPorRemessaId = new HashMap<>();
        private List<Map<String, Object>> listaGeral = Collections.emptyList();

        void definirRemessa(Long id, Map<String, Object> remessa) {
            remessasPorId.put(id, remessa);
        }

        void definirItens(Long remessaId, List<Map<String, Object>> itens) {
            itensPorRemessaId.put(remessaId, itens);
        }

        void definirListaRemessas(List<Map<String, Object>> lista) {
            this.listaGeral = lista;
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            return listaGeral;
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            if (args == null || args.length == 0 || !(args[0] instanceof Long id)) {
                return Collections.emptyList();
            }

            if (sql.contains("FROM remessas")) {
                Map<String, Object> remessa = remessasPorId.get(id);
                return remessa != null ? List.of(remessa) : Collections.emptyList();
            }

            if (sql.contains("FROM itens_remessa")) {
                return itensPorRemessaId.getOrDefault(id, Collections.emptyList());
            }

            return Collections.emptyList();
        }
    }
}

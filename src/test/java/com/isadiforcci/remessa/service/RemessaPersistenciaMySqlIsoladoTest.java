package com.isadiforcci.remessa.service;

import com.isadiforcci.config.VerificadorDataSourceTeste;
import com.isadiforcci.remessa.dto.ConferirEntradaRemessaDTO;
import com.isadiforcci.remessa.dto.ConferirItemRemessaDTO;
import com.isadiforcci.remessa.dto.LoteEntradaItemDTO;
import com.isadiforcci.remessa.dto.ResolverDivergenciaUnidadeDTO;
import com.isadiforcci.remessa.dto.SalvarItemRemessaDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService.EstadoPrevia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Testes reais de persistência transacional no MySQL isolado (diforcci_test),
 * utilizando exclusivamente o usuário restrito diforcci_test_user e a trava
 * VerificadorDataSourceTeste (Fase 4.8B).
 */
@DisplayName("Fase 4.8B — Testes Reais de Persistência Transacional no MySQL Isolado (diforcci_test)")
class RemessaPersistenciaMySqlIsoladoTest {

    private static final String SESSAO_TESTE = "sessao-mysql-isolado-48b";

    private static DataSource dataSourceProtegido;
    private static JdbcTemplate jdbcTemplate;
    private static DataSourceTransactionManager transactionManager;

    private GerenciadorPreviaAutenticadaService gerenciadorPrevia;
    private RemessaService remessaServiceTransacional;

    private long produtoAlphaId;
    private long produtoBetaId;

    @BeforeAll
    static void configurarConexaoMySqlIsolada() {
        String url = System.getenv("DIFORCCI_TEST_DB_URL");
        if (url == null || url.isBlank()) {
            url = "jdbc:mysql://localhost:3306/diforcci_test";
        }
        String user = System.getenv("DIFORCCI_TEST_DB_USERNAME");
        String password = System.getenv("DIFORCCI_TEST_DB_PASSWORD");

        assumeTrue(
                user != null && !user.isBlank() && password != null && !password.isBlank(),
                "Variáveis DIFORCCI_TEST_DB_USERNAME e DIFORCCI_TEST_DB_PASSWORD necessárias para teste real no MySQL."
        );

        DriverManagerDataSource rawDs = new DriverManagerDataSource(url, user, password);
        rawDs.setDriverClassName("com.mysql.cj.jdbc.Driver");

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");

        VerificadorDataSourceTeste verificador = new VerificadorDataSourceTeste();
        verificador.setEnvironment(env);

        dataSourceProtegido = (DataSource) verificador.postProcessAfterInitialization(rawDs, "dataSource");
        jdbcTemplate = new JdbcTemplate(dataSourceProtegido);
        transactionManager = new DataSourceTransactionManager(dataSourceProtegido);
    }

    @BeforeEach
    void prepararAmbienteFicticio() {
        limparTabelasDeTeste();

        Clock clockFixo = Clock.fixed(Instant.parse("2026-11-26T15:00:00Z"), ZoneOffset.UTC);
        gerenciadorPrevia = new GerenciadorPreviaAutenticadaService(
                clockFixo,
                GerenciadorPreviaAutenticadaService.EXPIRACAO_PADRAO
        );

        remessaServiceTransacional = criarRemessaServiceComProxyTransacional(jdbcTemplate, gerenciadorPrevia);

        produtoAlphaId = inserirProdutoFicticio("PRODUTO FICTICIO TESTE ALPHA", "FICT-101", "KG", "04061010");
        produtoBetaId = inserirProdutoFicticio("PRODUTO FICTICIO TESTE BETA", "FICT-202", "UN", "04051000");
    }

    @AfterEach
    void limparAposTeste() {
        if (jdbcTemplate != null) {
            limparTabelasDeTeste();
        }
    }

    private void limparTabelasDeTeste() {
        jdbcTemplate.update("DELETE FROM movimentacoes_estoque");
        jdbcTemplate.update("DELETE FROM itens_pedido");
        jdbcTemplate.update("DELETE FROM pedidos");
        jdbcTemplate.update("DELETE FROM clientes");
        jdbcTemplate.update("DELETE FROM lotes_remessa");
        jdbcTemplate.update("DELETE FROM itens_remessa");
        jdbcTemplate.update("DELETE FROM remessas");
        jdbcTemplate.update("DELETE FROM produtos");
    }

    private long inserirProdutoFicticio(String nome, String codigoFabrica, String unidade, String ncm) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO produtos (nome, quantidade, unidade, ncm, codigo_fabrica) VALUES (?, 0.00, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, nome);
            ps.setString(2, unidade);
            ps.setString(3, ncm);
            ps.setString(4, codigoFabrica);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    private RemessaService criarRemessaServiceComProxyTransacional(
            JdbcTemplate template,
            GerenciadorPreviaAutenticadaService gerenciador) {
        RemessaService alvo = new RemessaService(template, gerenciador);
        TransactionInterceptor interceptor = new TransactionInterceptor(
                transactionManager,
                new AnnotationTransactionAttributeSource()
        );
        ProxyFactory pf = new ProxyFactory(alvo);
        pf.setProxyTargetClass(true);
        pf.addAdvice(interceptor);
        return (RemessaService) pf.getProxy();
    }

    @Test
    @DisplayName("1. Persiste cabeçalho e itens com status PENDENTE, precisão DECIMAL(12,3), sem alterar estoque e consumindo a prévia")
    void devePersistirRemessaEItensComPrecisaoDecimalESemMovimentarEstoque() {
        List<Map<String, Object>> itensExtraidosPdf = List.of(
                Map.of("codigo", "FICT-101", "unidade", "KG", "quantidade", new BigDecimal("125.375")),
                Map.of("codigo", "FICT-202", "unidade", "UN", "quantidade", new BigDecimal("0.005"))
        );
        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensExtraidosPdf);
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "00048001",
                LocalDate.of(2026, 11, 26),
                "FORNECEDOR FICTICIO DE TESTE LTDA",
                "Observação de teste de persistência MySQL",
                List.of(
                        new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("125.375"), "KG"),
                        new SalvarItemRemessaDTO("FICT-202", produtoBetaId, new BigDecimal("0.005"), "UN")
                )
        );

        Map<String, Object> resposta = remessaServiceTransacional.salvarRemessa(dto, SESSAO_TESTE);
        long remessaId = ((Number) resposta.get("id")).longValue();
        assertTrue(remessaId > 0);
        assertEquals("00048001", resposta.get("numero"));
        assertEquals("PENDENTE", resposta.get("status"));
        assertEquals(2, resposta.get("total_itens"));

        // 1. Verifica cabeçalho físico no MySQL
        Map<String, Object> remessaBanco = jdbcTemplate.queryForMap(
                "SELECT id, numero, data_recebimento, origem, observacoes, status FROM remessas WHERE id = ?",
                remessaId
        );
        assertEquals("00048001", remessaBanco.get("numero"));
        assertEquals("PENDENTE", remessaBanco.get("status"));
        assertEquals("FORNECEDOR FICTICIO DE TESTE LTDA", remessaBanco.get("origem"));

        // 2. Verifica itens físicos e precisão DECIMAL(12,3) no MySQL
        List<Map<String, Object>> itensBanco = jdbcTemplate.queryForList(
                "SELECT produto_id, quantidade, unidade, lote, validade FROM itens_remessa WHERE remessa_id = ? ORDER BY id",
                remessaId
        );
        assertEquals(2, itensBanco.size());

        BigDecimal qtd1 = (BigDecimal) itensBanco.get(0).get("quantidade");
        assertEquals(0, new BigDecimal("125.375").compareTo(qtd1));
        assertEquals(3, qtd1.scale());
        assertEquals("KG", itensBanco.get(0).get("unidade"));
        assertNull(itensBanco.get(0).get("lote"));
        assertNull(itensBanco.get(0).get("validade"));

        BigDecimal qtd2 = (BigDecimal) itensBanco.get(1).get("quantidade");
        assertEquals(0, new BigDecimal("0.005").compareTo(qtd2));
        assertEquals(3, qtd2.scale());
        assertEquals("UN", itensBanco.get(1).get("unidade"));
        assertNull(itensBanco.get(1).get("lote"));
        assertNull(itensBanco.get(1).get("validade"));

        // 3. Verifica ausência absoluta de movimentações de estoque ou alterações em produtos
        Integer movCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM movimentacoes_estoque", Integer.class);
        Integer lotesCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM lotes_remessa", Integer.class);
        BigDecimal saldoProd1 = jdbcTemplate.queryForObject(
                "SELECT quantidade FROM produtos WHERE id = ?", BigDecimal.class, produtoAlphaId
        );
        assertEquals(0, movCount);
        assertEquals(0, lotesCount);
        assertEquals(0, BigDecimal.ZERO.compareTo(saldoProd1));

        // 4. Verifica consumo definitivo da prévia após commit
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));

        SalvarRemessaDTO tentativaReuso = new SalvarRemessaDTO(
                previaId,
                "00048002",
                LocalDate.of(2026, 11, 26),
                "FORNECEDOR FICTICIO",
                null,
                dto.getItens()
        );
        ResponseStatusException exReuso = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(tentativaReuso, SESSAO_TESTE)
        );
        assertEquals(HttpStatus.CONFLICT, exReuso.getStatusCode());
    }

    @Test
    @DisplayName("2. Rejeita número de remessa duplicado com HTTP 409 e preserva integridade da constraint UNIQUE no MySQL")
    void deveRejeitarNumeroRemessaDuplicadoNoMySql() {
        List<Map<String, Object>> itensPdf = List.of(
                Map.of("codigo", "FICT-101", "unidade", "KG", "quantidade", new BigDecimal("50.000"))
        );

        String previa1 = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensPdf);
        SalvarRemessaDTO dto1 = new SalvarRemessaDTO(
                previa1,
                "NF-DUP-0099",
                LocalDate.of(2026, 11, 26),
                "ORIGEM TESTE",
                null,
                List.of(new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("50.000"), "KG"))
        );
        remessaServiceTransacional.salvarRemessa(dto1, SESSAO_TESTE);

        // Nova prévia tentando reutilizar o mesmo número de NF
        String previa2 = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensPdf);
        SalvarRemessaDTO dtoDuplicado = new SalvarRemessaDTO(
                previa2,
                "NF-DUP-0099",
                LocalDate.of(2026, 11, 26),
                "ORIGEM TESTE 2",
                null,
                List.of(new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("50.000"), "KG"))
        );

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> remessaServiceTransacional.salvarRemessa(dtoDuplicado, SESSAO_TESTE)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        // A prévia 2 deve ter sido liberada pelo rollback e continuar DISPONIVEL
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previa2));

        // Confirma também a constraint UNIQUE física diretamente no MySQL
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO remessas (numero, data_recebimento, status) VALUES ('NF-DUP-0099', '2026-11-26', 'PENDENTE')"
                )
        );
    }

    @Test
    @DisplayName("3. Valida chaves estrangeiras reais do InnoDB em itens_remessa (remessa_id e produto_id)")
    void deveValidarChavesEstrangeirasNoInnoDb() {
        // FK para remessa_id inexistente
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade) VALUES (?, ?, 10.000, 'KG')",
                        999999L, produtoAlphaId
                )
        );

        // Cria uma remessa válida e tenta inserir item com produto_id inexistente
        jdbcTemplate.update(
                "INSERT INTO remessas (numero, data_recebimento, status) VALUES ('NF-FK-TEST', '2026-11-26', 'PENDENTE')"
        );
        Long remessaId = jdbcTemplate.queryForObject(
                "SELECT id FROM remessas WHERE numero = 'NF-FK-TEST'", Long.class
        );

        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade) VALUES (?, ?, 10.000, 'KG')",
                        remessaId, 888888L
                )
        );
    }

    @Test
    @DisplayName("4. Executa rollback físico completo no InnoDB quando o 2º item falha, sem deixar remessa órfã e liberando a prévia")
    void deveExecutarRollbackFisicoCompletoQuandoSegundoItemFalharELiberarPrevia() {
        List<Map<String, Object>> itensPdf = List.of(
                Map.of("codigo", "FICT-101", "unidade", "KG", "quantidade", new BigDecimal("10.500")),
                Map.of("codigo", "FICT-202", "unidade", "UN", "quantidade", new BigDecimal("20.000"))
        );
        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensPdf);

        AtomicInteger contadorInsertItens = new AtomicInteger(0);

        // JdbcTemplate real apontando para diforcci_test que simula falha física ao inserir o 2º item
        JdbcTemplate jdbcComFalhaNoSegundoItem = new JdbcTemplate(dataSourceProtegido) {
            @Override
            public int update(PreparedStatementCreator psc) {
                int chamada = contadorInsertItens.incrementAndGet();
                if (chamada == 2) {
                    throw new DataIntegrityViolationException("Falha simulada no 2º INSERT INTO itens_remessa para teste de rollback InnoDB");
                }
                return super.update(psc);
            }
        };

        RemessaService serviceComFalha = criarRemessaServiceComProxyTransacional(
                jdbcComFalhaNoSegundoItem,
                gerenciadorPrevia
        );

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "00048999",
                LocalDate.of(2026, 11, 26),
                "FORNECEDOR ROLLBACK TEST",
                null,
                List.of(
                        new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("10.500"), "KG"),
                        new SalvarItemRemessaDTO("FICT-202", produtoBetaId, new BigDecimal("20.000"), "UN")
                )
        );

        // A execução deve falhar no 2º item e acionar o rollback transacional do InnoDB
        assertThrows(
                DataIntegrityViolationException.class,
                () -> serviceComFalha.salvarRemessa(dto, SESSAO_TESTE)
        );

        // 1. Verifica ausência total de cabeçalho órfão e de itens parciais no MySQL
        Integer totalRemessas = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM remessas", Integer.class);
        Integer totalItens = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM itens_remessa", Integer.class);
        assertEquals(0, totalRemessas, "Não pode existir cabeçalho de remessa órfão após rollback do 2º item");
        assertEquals(0, totalItens, "O 1º item inserido antes da falha deve ter sofrido rollback físico no InnoDB");

        // 2. Verifica que a sincronização transacional liberou a prévia de volta para DISPONIVEL
        assertEquals(EstadoPrevia.DISPONIVEL, gerenciadorPrevia.obterEstadoPrevia(previaId));

        // 3. Confirma que a mesma prévia pode ser salva com sucesso após a falha transitória
        Map<String, Object> resultadoSucesso = remessaServiceTransacional.salvarRemessa(dto, SESSAO_TESTE);
        assertNotNull(resultadoSucesso.get("id"));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM remessas", Integer.class));
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM itens_remessa", Integer.class));
        assertEquals(EstadoPrevia.CONSUMIDA, gerenciadorPrevia.obterEstadoPrevia(previaId));
    }

    @Test
    @DisplayName("5. Fase 4.9B: Persiste no MySQL isolado o fluxo completo de resolução de divergência (caso 5080: 360 UN -> 360 KG) e preserva identificação histórica")
    void devePersistirNoMySqlFluxoCompletoDeResolucaoDeDivergenciaEPreservarHistorico() {
        long produto5080Id = inserirProdutoFicticio("REQUEIJAO CREMOSO 1,5 KG FICTICIO", "5080", "KG", "04061010");

        List<Map<String, Object>> itensPdf = List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000")),
                Map.of("codigo", "FICT-101", "unidade", "KG", "quantidade", new BigDecimal("50.250"))
        );
        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensPdf);

        String justificativa = "Fornecedor informou incorretamente unidade UN na NF, quantidade numérica 360.000 confirmada em KG.";
        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(produto5080Id, "5080", justificativa, true),
                SESSAO_TESTE,
                "admin.auditoria@diforcci.com.br"
        );

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "000495080",
                LocalDate.of(2026, 11, 26),
                "FORNECEDOR LATICINIOS TESTE",
                "Remessa com resolução auditável de unidade",
                List.of(
                        new SalvarItemRemessaDTO("5080", produto5080Id, new BigDecimal("360.000"), "UN"),
                        new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("50.250"), "KG")
                )
        );

        Map<String, Object> salvo = remessaServiceTransacional.salvarRemessa(dto, SESSAO_TESTE);
        long remessaId = ((Number) salvo.get("id")).longValue();

        // Altera posteriormente o código de fábrica no catálogo para comprovar que o histórico da remessa
        // preserva o codigo_fabrica_original_nf ('5080') gravado no ato do recebimento
        jdbcTemplate.update("UPDATE produtos SET codigo_fabrica = '5080-NOVO-CAT' WHERE id = ?", produto5080Id);

        Map<String, Object> detalhes = remessaServiceTransacional.buscarPorIdComItens(remessaId);
        assertNotNull(detalhes);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itens = (List<Map<String, Object>>) detalhes.get("itens");
        assertEquals(2, itens.size());

        Map<String, Object> itemResolvido = itens.get(0);
        assertEquals("5080", itemResolvido.get("codigo_fabrica"));
        assertEquals("5080", itemResolvido.get("codigo_fabrica_original_nf"));
        assertEquals(1, ((Number) itemResolvido.get("ordem_item_nf")).intValue());
        assertEquals(1, ((Number) itemResolvido.get("ocorrencia_codigo_nf")).intValue());
        assertEquals(0, new BigDecimal("360.000").compareTo((BigDecimal) itemResolvido.get("quantidade")));
        assertEquals("KG", itemResolvido.get("unidade"));
        assertEquals("UN", itemResolvido.get("unidade_original_nf"));
        Object flagDiv = itemResolvido.get("divergencia_resolvida");
        boolean isResolvida = flagDiv instanceof Boolean b ? b : ((Number) flagDiv).intValue() == 1;
        assertTrue(isResolvida);
        assertEquals(justificativa, itemResolvido.get("justificativa_divergencia"));
        assertEquals("admin.auditoria@diforcci.com.br", itemResolvido.get("divergencia_resolvida_por"));
        assertNotNull(itemResolvido.get("data_resolucao_divergencia"));

        Map<String, Object> itemNormal = itens.get(1);
        assertEquals("FICT-101", itemNormal.get("codigo_fabrica_original_nf"));
        assertEquals(2, ((Number) itemNormal.get("ordem_item_nf")).intValue());
        assertEquals(1, ((Number) itemNormal.get("ocorrencia_codigo_nf")).intValue());
        assertEquals("KG", itemNormal.get("unidade"));
        assertEquals("KG", itemNormal.get("unidade_original_nf"));
        Object flagNormal = itemNormal.get("divergencia_resolvida");
        boolean isNormalResolvida = flagNormal instanceof Boolean b ? b : ((Number) flagNormal).intValue() == 1;
        assertFalse(isNormalResolvida);
        assertNull(itemNormal.get("justificativa_divergencia"));
    }

    @Test
    @DisplayName("6. Fase 4.9D.1: Consulta vw_estoque_lotes no MySQL isolado (diforcci_test) retorna lista vazia quando não há lotes ou movimentações")
    void deveConsultarViewEstoqueLotesNoMySqlIsoladoComRetornoVazioSemMovimentacoes() {
        com.isadiforcci.estoque.service.EstoqueService estoqueService =
                new com.isadiforcci.estoque.service.EstoqueService(jdbcTemplate);
        List<Map<String, Object>> lotes = estoqueService.listarEstoque();
        assertNotNull(lotes);
        assertTrue(lotes.isEmpty(), "Sem lotes ou movimentações de estoque, a view deve retornar 0 registros.");
    }

    @Test
    @DisplayName("7. Fase 5: Confere entrada com múltiplos lotes no MySQL isolado, valida soma BigDecimal, rollback em falha, bloqueio de duplicidade e saldo em vw_estoque_lotes")
    void deveValidarConferenciaDeEntradaCompletaMultiplosLotesRollbackDuplicidadeESaldoEstoqueNoMySql() {
        long produto5080Id = inserirProdutoFicticio("REQUEIJAO CREMOSO 1,5 KG FICTICIO", "5080", "KG", "04061010");

        List<Map<String, Object>> itensPdf = List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000")),
                Map.of("codigo", "FICT-101", "unidade", "KG", "quantidade", new BigDecimal("50.250"))
        );
        String previaId = gerenciadorPrevia.registrarPrevia(SESSAO_TESTE, itensPdf);

        String justificativa = "Fornecedor informou UN na NF, conferência física confirmou 360.000 KG conforme catálogo.";
        remessaServiceTransacional.resolverDivergenciaUnidadePrevia(
                previaId,
                1,
                new ResolverDivergenciaUnidadeDTO(produto5080Id, "5080", justificativa, true),
                SESSAO_TESTE,
                "admin.auditoria@diforcci.test"
        );

        SalvarRemessaDTO dtoSalvar = new SalvarRemessaDTO(
                previaId,
                "000057690-F5",
                LocalDate.of(2026, 11, 27),
                "LATICINIOS ALTO ALEGRE TESTE FASE 5",
                "Remessa para teste completo de entrada física Fase 5",
                List.of(
                        new SalvarItemRemessaDTO("5080", produto5080Id, new BigDecimal("360.000"), "UN"),
                        new SalvarItemRemessaDTO("FICT-101", produtoAlphaId, new BigDecimal("50.250"), "KG")
                )
        );

        Map<String, Object> remessaSalva = remessaServiceTransacional.salvarRemessa(dtoSalvar, SESSAO_TESTE);
        long remessaId = ((Number) remessaSalva.get("id")).longValue();

        Map<String, Object> detalhesPendentes = remessaServiceTransacional.buscarPorIdComItens(remessaId);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itensSalvos = (List<Map<String, Object>>) detalhesPendentes.get("itens");
        assertEquals(2, itensSalvos.size());
        long item5080RemessaId = ((Number) itensSalvos.get(0).get("id")).longValue();
        long itemAlphaRemessaId = ((Number) itensSalvos.get(1).get("id")).longValue();

        // 1. Rejeição de quantidades inconsistentes (soma dos lotes != 360.000) -> 400 Bad Request + Zero escritas
        ConferirEntradaRemessaDTO dtoSomaInconsistente = new ConferirEntradaRemessaDTO(List.of(
                new ConferirItemRemessaDTO(item5080RemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-5080-A", LocalDate.of(2027, 3, 15), new BigDecimal("200.000")),
                        new LoteEntradaItemDTO("LOTE-5080-B", LocalDate.of(2027, 4, 20), new BigDecimal("150.000")) // Soma 350 != 360
                )),
                new ConferirItemRemessaDTO(itemAlphaRemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-ALPHA-1", LocalDate.of(2027, 5, 10), new BigDecimal("50.250"))
                ))
        ));

        org.springframework.web.server.ResponseStatusException exSoma = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> remessaServiceTransacional.conferirEntradaRemessa(remessaId, dtoSomaInconsistente, "admin@diforcci.test")
        );
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, exSoma.getStatusCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM lotes_remessa", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM movimentacoes_estoque", Integer.class));
        assertEquals("PENDENTE", jdbcTemplate.queryForObject("SELECT status FROM remessas WHERE id = ?", String.class, remessaId));

        // 2. Rejeição de item ausente ou ID pertencente a outra remessa
        ConferirEntradaRemessaDTO dtoItemAusente = new ConferirEntradaRemessaDTO(List.of(
                new ConferirItemRemessaDTO(item5080RemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-5080-A", LocalDate.of(2027, 3, 15), new BigDecimal("360.000"))
                ))
        ));
        org.springframework.web.server.ResponseStatusException exAusente = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> remessaServiceTransacional.conferirEntradaRemessa(remessaId, dtoItemAusente, "admin@diforcci.test")
        );
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, exAusente.getStatusCode());

        // 3. Rollback transacional completo no InnoDB em caso de falha após inserir o 1º lote e 1ª movimentação
        java.util.concurrent.atomic.AtomicInteger contadorInsertsLotes = new java.util.concurrent.atomic.AtomicInteger(0);
        JdbcTemplate jdbcComFalhaNoSegundoLote = new JdbcTemplate(dataSourceProtegido) {
            @Override
            public int update(org.springframework.jdbc.core.PreparedStatementCreator psc, KeyHolder generatedKeyHolder) {
                int chamada = contadorInsertsLotes.incrementAndGet();
                if (chamada == 2) {
                    throw new DataIntegrityViolationException("Falha simulada no 2º INSERT INTO lotes_remessa para teste de rollback físico InnoDB");
                }
                return super.update(psc, generatedKeyHolder);
            }
        };
        RemessaService serviceComFalhaFase5 = criarRemessaServiceComProxyTransacional(
                jdbcComFalhaNoSegundoLote,
                gerenciadorPrevia
        );

        ConferirEntradaRemessaDTO dtoFalhaSegundoItem = new ConferirEntradaRemessaDTO(List.of(
                new ConferirItemRemessaDTO(item5080RemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-5080-PRIMEIRO-OK", LocalDate.of(2027, 3, 15), new BigDecimal("360.000"))
                )),
                new ConferirItemRemessaDTO(itemAlphaRemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-FALHA-ROLLBACK", LocalDate.of(2027, 5, 10), new BigDecimal("50.250"))
                ))
        ));
        assertThrows(
                DataIntegrityViolationException.class,
                () -> serviceComFalhaFase5.conferirEntradaRemessa(remessaId, dtoFalhaSegundoItem, "admin@diforcci.test")
        );
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM lotes_remessa", Integer.class),
                "Rollback físico no InnoDB deve desfazer o lote inserido no 1º item");
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM movimentacoes_estoque", Integer.class),
                "Rollback físico no InnoDB deve desfazer a movimentação ENTRADA inserida no 1º item");
        assertEquals("PENDENTE", jdbcTemplate.queryForObject("SELECT status FROM remessas WHERE id = ?", String.class, remessaId));

        // 4. Entrada válida com múltiplos lotes e proteção contra requisições concorrentes (SELECT ... FOR UPDATE)
        ConferirEntradaRemessaDTO dtoValido = new ConferirEntradaRemessaDTO(List.of(
                new ConferirItemRemessaDTO(item5080RemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-5080-A", LocalDate.of(2027, 3, 15), new BigDecimal("200.000")),
                        new LoteEntradaItemDTO("LOTE-5080-B", LocalDate.of(2027, 4, 20), new BigDecimal("160.000"))
                )),
                new ConferirItemRemessaDTO(itemAlphaRemessaId, List.of(
                        new LoteEntradaItemDTO("LOTE-ALPHA-1", LocalDate.of(2027, 5, 10), new BigDecimal("30.125")),
                        new LoteEntradaItemDTO("LOTE-ALPHA-2", LocalDate.of(2027, 6, 10), new BigDecimal("20.125"))
                ))
        ));

        java.util.concurrent.CyclicBarrier barreira = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.atomic.AtomicInteger sucessosConcorrentes = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicInteger conflitos409Concorrentes = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<Map<String, Object>> refResultadoSucesso = new java.util.concurrent.atomic.AtomicReference<>();

        Runnable tarefaConcorrente = () -> {
            try {
                barreira.await();
                Map<String, Object> res = remessaServiceTransacional.conferirEntradaRemessa(
                        remessaId,
                        dtoValido,
                        "admin@diforcci.test"
                );
                sucessosConcorrentes.incrementAndGet();
                refResultadoSucesso.set(res);
            } catch (org.springframework.web.server.ResponseStatusException ex) {
                if (ex.getStatusCode() == org.springframework.http.HttpStatus.CONFLICT) {
                    conflitos409Concorrentes.incrementAndGet();
                }
            } catch (Exception ignored) {
            }
        };

        Thread t1 = new Thread(tarefaConcorrente);
        Thread t2 = new Thread(tarefaConcorrente);
        t1.start();
        t2.start();
        try {
            t1.join(10000);
            t2.join(10000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        assertEquals(1, sucessosConcorrentes.get(), "Apenas uma requisição concorrente deve confirmar a entrada");
        assertEquals(1, conflitos409Concorrentes.get(), "A segunda requisição concorrente deve ser bloqueada com HTTP 409");

        Map<String, Object> resultadoEntrada = refResultadoSucesso.get();
        assertNotNull(resultadoEntrada);
        assertEquals("CONCLUIDA", resultadoEntrada.get("status"));
        assertEquals(2, resultadoEntrada.get("totalItens"));
        assertEquals(4, resultadoEntrada.get("totalLotes"));
        assertEquals(4, resultadoEntrada.get("totalMovimentacoes"));

        // 4. Bloqueio de entrada duplicada -> HTTP 409 Conflict
        org.springframework.web.server.ResponseStatusException exDuplicada = assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> remessaServiceTransacional.conferirEntradaRemessa(remessaId, dtoValido, "admin@diforcci.test")
        );
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, exDuplicada.getStatusCode());

        // 5. Conferência física no MySQL: preservação das 8 colunas de auditoria, lote/validade legados NULL,
        // 4 registros em lotes_remessa, 4 registros ENTRADA em movimentacoes_estoque e saldos em vw_estoque_lotes
        Map<String, Object> detalhesConcluidos = remessaServiceTransacional.buscarPorIdComItens(remessaId);
        assertEquals("CONCLUIDA", detalhesConcluidos.get("status"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itensConcluidos = (List<Map<String, Object>>) detalhesConcluidos.get("itens");
        Map<String, Object> item5080Concluido = itensConcluidos.get(0);

        assertEquals("5080", item5080Concluido.get("codigo_fabrica_original_nf"));
        assertEquals(1, ((Number) item5080Concluido.get("ordem_item_nf")).intValue());
        assertEquals(1, ((Number) item5080Concluido.get("ocorrencia_codigo_nf")).intValue());
        assertEquals("KG", item5080Concluido.get("unidade"));
        assertEquals("UN", item5080Concluido.get("unidade_original_nf"));
        assertEquals(justificativa, item5080Concluido.get("justificativa_divergencia"));
        assertEquals("admin.auditoria@diforcci.test", item5080Concluido.get("divergencia_resolvida_por"));
        assertNotNull(item5080Concluido.get("data_resolucao_divergencia"));
        assertNull(item5080Concluido.get("lote"), "Não deve inventar valores resumidos na coluna legada lote");
        assertNull(item5080Concluido.get("validade"), "Não deve inventar valores resumidos na coluna legada validade");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lotes5080 = (List<Map<String, Object>>) item5080Concluido.get("lotes");
        assertEquals(2, lotes5080.size());
        assertEquals("LOTE-5080-A", lotes5080.get(0).get("numero_lote"));
        assertEquals(0, new BigDecimal("200.000").compareTo((BigDecimal) lotes5080.get(0).get("quantidade")));
        assertEquals("LOTE-5080-B", lotes5080.get(1).get("numero_lote"));
        assertEquals(0, new BigDecimal("160.000").compareTo((BigDecimal) lotes5080.get(1).get("quantidade")));

        // 6. Consulta do saldo resultante em vw_estoque_lotes via EstoqueService
        com.isadiforcci.estoque.service.EstoqueService estoqueService =
                new com.isadiforcci.estoque.service.EstoqueService(jdbcTemplate);
        List<Map<String, Object>> saldosView = estoqueService.listarEstoque();
        assertEquals(4, saldosView.size());

        BigDecimal somaSaldo5080 = saldosView.stream()
                .filter(l -> "5080".equals(l.get("codigoFabrica")))
                .map(l -> (BigDecimal) l.get("saldoAtual"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("360.000").compareTo(somaSaldo5080));
    }
}

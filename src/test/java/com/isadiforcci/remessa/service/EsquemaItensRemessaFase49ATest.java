package com.isadiforcci.remessa.service;

import com.isadiforcci.config.VerificadorDataSourceTeste;
import com.isadiforcci.remessa.dto.SalvarItemRemessaDTO;
import com.isadiforcci.remessa.dto.SalvarRemessaDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Testes reais de validação do novo esquema de itens_remessa (Fase 4.9A)
 * no banco MySQL isolado (diforcci_test) utilizando diforcci_test_user.
 */
@DisplayName("Fase 4.9A — Validação do Esquema e Constraints de Auditoria em diforcci_test.itens_remessa")
class EsquemaItensRemessaFase49ATest {

    private static DataSource dataSourceProtegido;
    private static JdbcTemplate jdbcTemplate;
    private static DataSourceTransactionManager transactionManager;

    private long produtoRequeijaoId;
    private long produtoMussarelaId;
    private long remessaPadraoId;

    @BeforeAll
    static void configurarDataSourceDeTeste() {
        String url = System.getenv("DIFORCCI_TEST_DB_URL");
        if (url == null || url.isBlank()) {
            url = "jdbc:mysql://localhost:3306/diforcci_test";
        }
        String user = System.getenv("DIFORCCI_TEST_DB_USERNAME");
        String password = System.getenv("DIFORCCI_TEST_DB_PASSWORD");

        assumeTrue(
                user != null && !user.isBlank() && password != null && !password.isBlank(),
                "Credenciais de diforcci_test ausentes no ambiente."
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
    void prepararDadosFicticiosBase() {
        limparTabelas();

        produtoRequeijaoId = inserirProdutoFicticio("PRODUTO FICTICIO REQUEIJAO 1,5 KG", "FICT-5080", "KG", "04061010");
        produtoMussarelaId = inserirProdutoFicticio("PRODUTO FICTICIO MUSSARELA", "FICT-250", "KG", "04061010");
        remessaPadraoId = inserirRemessaFicticia("NF-49A-0001", LocalDate.of(2026, 11, 26));
    }

    @AfterEach
    void limparDadosAposTeste() {
        if (jdbcTemplate != null) {
            limparTabelas();
        }
    }

    private void limparTabelas() {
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

    private long inserirRemessaFicticia(String numero, LocalDate data) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO remessas (numero, data_recebimento, origem, status) VALUES (?, ?, 'FORNECEDOR FICTICIO', 'PENDENTE')",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, numero);
            ps.setDate(2, java.sql.Date.valueOf(data));
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    private void assertViolacaoCheckConstraint(String nomeConstraintEsperada, Executable acao) {
        DataAccessException ex = assertThrows(DataAccessException.class, acao);
        String msg = ex.getMessage() != null ? ex.getMessage() : "";
        assertTrue(
                msg.contains(nomeConstraintEsperada),
                "Esperava violação da CHECK constraint '" + nomeConstraintEsperada + "', mas recebeu: " + msg
        );
    }

    @Test
    @DisplayName("1. Compatibilidade com registros legados e com o INSERT do backend atual (RemessaService)")
    void deveManterCompatibilidadeComRegistrosLegadosEInsertDoBackendAtual() {
        // 1.1 INSERT legado direto (múltiplos itens na mesma remessa com colunas novas nulas)
        jdbcTemplate.update(
                "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade, lote, validade) VALUES (?, ?, 360.000, 'KG', NULL, NULL)",
                remessaPadraoId, produtoRequeijaoId
        );
        jdbcTemplate.update(
                "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade, lote, validade) VALUES (?, ?, 120.500, 'KG', NULL, NULL)",
                remessaPadraoId, produtoMussarelaId
        );

        List<Map<String, Object>> legados = jdbcTemplate.queryForList(
                "SELECT * FROM itens_remessa WHERE remessa_id = ? ORDER BY id",
                remessaPadraoId
        );
        assertEquals(2, legados.size());
        Map<String, Object> itemLegado = legados.get(0);
        assertNull(itemLegado.get("codigo_fabrica_original_nf"));
        assertNull(itemLegado.get("ordem_item_nf"));
        assertNull(itemLegado.get("ocorrencia_codigo_nf"));
        assertNull(itemLegado.get("unidade_original_nf"));
        assertEquals(false, itemLegado.get("divergencia_resolvida") instanceof Boolean b ? b : ((Number) itemLegado.get("divergencia_resolvida")).intValue() != 0);
        assertNull(itemLegado.get("justificativa_divergencia"));
        assertNull(itemLegado.get("divergencia_resolvida_por"));
        assertNull(itemLegado.get("data_resolucao_divergencia"));

        // 1.2 Fluxo completo pelo RemessaService atual sem modificações em src/main
        Clock clock = Clock.fixed(Instant.parse("2026-11-26T16:00:00Z"), ZoneOffset.UTC);
        GerenciadorPreviaAutenticadaService gerenciador = new GerenciadorPreviaAutenticadaService(
                clock, GerenciadorPreviaAutenticadaService.EXPIRACAO_PADRAO
        );
        RemessaService serviceAlvo = new RemessaService(jdbcTemplate, gerenciador);
        ProxyFactory pf = new ProxyFactory(serviceAlvo);
        pf.setProxyTargetClass(true);
        pf.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        RemessaService remessaService = (RemessaService) pf.getProxy();

        String previaId = gerenciador.registrarPrevia("sessao-49a", List.of(
                Map.of("codigo", "FICT-250", "unidade", "KG", "quantidade", new BigDecimal("85.250"))
        ));
        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                previaId,
                "NF-49A-BACKEND-ATUAL",
                LocalDate.of(2026, 11, 26),
                "LATICINIOS FICTICIOS",
                null,
                List.of(new SalvarItemRemessaDTO("FICT-250", produtoMussarelaId, new BigDecimal("85.250"), "KG"))
        );

        Map<String, Object> salvo = remessaService.salvarRemessa(dto, "sessao-49a");
        assertNotNull(salvo.get("id"));
        assertEquals("PENDENTE", salvo.get("status"));
    }

    @Test
    @DisplayName("2. Aceita registros com auditoria completa (divergência resolvida) e múltiplas ocorrências do mesmo código na NF")
    void deveAceitarRegistrosComAuditoriaCompletaEMultiplasOcorrencias() {
        // Simula e-mail administrativo longo (até 150 caracteres como em usuarios.email)
        String emailAdmin150 = "administrador.auditoria.remessas.responsavel.conferencia.fiscal.interna.unidade.catalogo"
                + "@gestao-operacional-corporativa-diforcci-laticinios.com.br";
        assertTrue(emailAdmin150.length() > 100 && emailAdmin150.length() <= 150);

        LocalDateTime utcAgora = LocalDateTime.ofInstant(Instant.parse("2026-11-26T18:45:00Z"), ZoneOffset.UTC);

        String sqlInsertAuditoria = """
            INSERT INTO itens_remessa (
                remessa_id, produto_id,
                codigo_fabrica_original_nf, ordem_item_nf, ocorrencia_codigo_nf,
                quantidade, unidade, unidade_original_nf,
                divergencia_resolvida, justificativa_divergencia,
                divergencia_resolvida_por, data_resolucao_divergencia
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

        // 1ª ocorrência do código FICT-5080 na linha 1 (com divergência resolvida: 360.000 UN -> 360.000 KG)
        jdbcTemplate.update(
                sqlInsertAuditoria,
                remessaPadraoId, produtoRequeijaoId,
                "FICT-5080", 1, 1,
                new BigDecimal("360.000"), "KG", "UN",
                1, "Fornecedor informou unidade UN na nota fiscal, mas a quantidade 360.000 corresponde a KG conferidos.",
                emailAdmin150, Timestamp.valueOf(utcAgora)
        );

        // 2ª ocorrência do mesmo código FICT-5080 na linha 2 da mesma NF
        jdbcTemplate.update(
                sqlInsertAuditoria,
                remessaPadraoId, produtoRequeijaoId,
                "FICT-5080", 2, 2,
                new BigDecimal("180.000"), "KG", "UN",
                1, "Segunda linha do código FICT-5080 na mesma NF também emitida em UN para peso real em KG.",
                emailAdmin150, Timestamp.valueOf(utcAgora)
        );

        // 3º item normal (sem divergência) mas com identificação histórica e unidade_original_nf preenchida igual à interna
        jdbcTemplate.update(
                sqlInsertAuditoria,
                remessaPadraoId, produtoMussarelaId,
                "FICT-250", 3, 1,
                new BigDecimal("95.750"), "KG", "KG",
                0, null, null, null
        );

        List<Map<String, Object>> itens = jdbcTemplate.queryForList(
                "SELECT * FROM itens_remessa WHERE remessa_id = ? ORDER BY ordem_item_nf",
                remessaPadraoId
        );
        assertEquals(3, itens.size());

        Map<String, Object> item1 = itens.get(0);
        assertEquals("FICT-5080", item1.get("codigo_fabrica_original_nf"));
        assertEquals(1, ((Number) item1.get("ordem_item_nf")).intValue());
        assertEquals(1, ((Number) item1.get("ocorrencia_codigo_nf")).intValue());
        assertEquals(0, new BigDecimal("360.000").compareTo((BigDecimal) item1.get("quantidade")));
        assertEquals(3, ((BigDecimal) item1.get("quantidade")).scale());
        assertEquals("KG", item1.get("unidade"));
        assertEquals("UN", item1.get("unidade_original_nf"));
        assertEquals(emailAdmin150, item1.get("divergencia_resolvida_por"));
        assertNotNull(item1.get("data_resolucao_divergencia"));
    }

    @Test
    @DisplayName("3. Rejeita divergências sem justificativa, com justificativa em branco ou menor que 10 caracteres")
    void deveRejeitarDivergenciaSemJustificativaValida() {
        String sql = """
            INSERT INTO itens_remessa (
                remessa_id, produto_id, codigo_fabrica_original_nf, ordem_item_nf, ocorrencia_codigo_nf,
                quantidade, unidade, unidade_original_nf,
                divergencia_resolvida, justificativa_divergencia, divergencia_resolvida_por, data_resolucao_divergencia
            ) VALUES (?, ?, 'FICT-5080', 1, 1, 360.000, 'KG', 'UN', 1, ?, 'admin@diforcci.com', '2026-11-26 18:00:00')
            """;

        // Justificativa NULL
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, null)
        );

        // Justificativa apenas com espaços
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, "            ")
        );

        // Justificativa curta (< 10 caracteres úteis)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, "ok 123")
        );
    }

    @Test
    @DisplayName("4. Rejeita divergências sem responsável ou sem data, valores de flag fora de {0,1} e metadados órfãos quando flag=0")
    void deveRejeitarDivergenciaSemResponsavelOuDataOuFlagInvalida() {
        String sql = """
            INSERT INTO itens_remessa (
                remessa_id, produto_id, codigo_fabrica_original_nf, ordem_item_nf, ocorrencia_codigo_nf,
                quantidade, unidade, unidade_original_nf,
                divergencia_resolvida, justificativa_divergencia, divergencia_resolvida_por, data_resolucao_divergencia
            ) VALUES (?, ?, 'FICT-5080', 1, 1, 360.000, 'KG', 'UN', ?, ?, ?, ?)
            """;

        String justValida = "Justificativa completa e auditável com mais de dez caracteres.";
        Timestamp dataUtc = Timestamp.valueOf("2026-11-26 18:00:00");

        // Sem responsável (NULL)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, 1, justValida, null, dataUtc)
        );

        // Responsável apenas espaços
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, 1, justValida, "   ", dataUtc)
        );

        // Sem data de resolução (NULL)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, 1, justValida, "admin@diforcci.com", null)
        );

        // Flag divergencia_resolvida = 2 (fora de 0 ou 1)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, 2, justValida, "admin@diforcci.com", dataUtc)
        );

        // Flag divergencia_resolvida = -1 (fora de 0 ou 1)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, -1, null, null, null)
        );

        // Flag divergencia_resolvida = 0, mas com justificativa preenchida (metadado órfão)
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade, unidade_original_nf, divergencia_resolvida, justificativa_divergencia) VALUES (?, ?, 10.000, 'KG', 'KG', 0, ?)",
                        remessaPadraoId, produtoMussarelaId, justValida
                )
        );
    }

    @Test
    @DisplayName("5. Rejeita unidades inconsistentes (unidades diferentes com flag=0 ou unidades iguais com flag=1)")
    void deveRejeitarUnidadesInconsistentes() {
        String justValida = "Justificativa completa para validação de unidades inconsistentes.";

        // Caso A: divergencia_resolvida = 0, mas unidade_original_nf ('UN') difere de unidade ('KG')
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(
                        """
                        INSERT INTO itens_remessa (
                            remessa_id, produto_id, quantidade, unidade, unidade_original_nf, divergencia_resolvida
                        ) VALUES (?, ?, 360.000, 'KG', 'UN', 0)
                        """,
                        remessaPadraoId, produtoRequeijaoId
                )
        );

        // Caso B: divergencia_resolvida = 1, mas unidade_original_nf ('KG') é igual a unidade ('KG')
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(
                        """
                        INSERT INTO itens_remessa (
                            remessa_id, produto_id, quantidade, unidade, unidade_original_nf,
                            divergencia_resolvida, justificativa_divergencia, divergencia_resolvida_por, data_resolucao_divergencia
                        ) VALUES (?, ?, 360.000, 'KG', 'kg', 1, ?, 'admin@diforcci.com', '2026-11-26 18:00:00')
                        """,
                        remessaPadraoId, produtoRequeijaoId, justValida
                )
        );

        // Caso C: divergencia_resolvida = 1, mas unidade_original_nf é NULL
        assertViolacaoCheckConstraint("chk_itens_remessa_auditoria_divergencia_diforcci", () ->
                jdbcTemplate.update(
                        """
                        INSERT INTO itens_remessa (
                            remessa_id, produto_id, quantidade, unidade, unidade_original_nf,
                            divergencia_resolvida, justificativa_divergencia, divergencia_resolvida_por, data_resolucao_divergencia
                        ) VALUES (?, ?, 360.000, 'KG', NULL, 1, ?, 'admin@diforcci.com', '2026-11-26 18:00:00')
                        """,
                        remessaPadraoId, produtoRequeijaoId, justValida
                )
        );
    }

    @Test
    @DisplayName("6. Rejeita ordens duplicadas e ocorrências duplicadas do mesmo código na mesma remessa")
    void deveRejeitarOrdensEOcorrenciasDuplicadasNaMesmaRemessa() {
        String sql = """
            INSERT INTO itens_remessa (
                remessa_id, produto_id, codigo_fabrica_original_nf, ordem_item_nf, ocorrencia_codigo_nf,
                quantidade, unidade, unidade_original_nf, divergencia_resolvida
            ) VALUES (?, ?, ?, ?, ?, 50.000, 'KG', 'KG', 0)
            """;

        // Insere item na ordem 1, código FICT-250, ocorrência 1
        jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", 1, 1);

        // Tenta inserir outro item na MESMA ordem_item_nf = 1 na mesma remessa
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoRequeijaoId, "FICT-5080", 1, 1)
        );

        // Tenta inserir outro item na ordem_item_nf = 2, mas repetindo (FICT-250, ocorrencia_codigo_nf = 1)
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", 2, 1)
        );
    }

    @Test
    @DisplayName("7. Rejeita identificações históricas parciais/incompletas ou com valores não positivos")
    void deveRejeitarIdentificacoesHistoricasIncompletasOuInvalidas() {
        String sql = """
            INSERT INTO itens_remessa (
                remessa_id, produto_id, codigo_fabrica_original_nf, ordem_item_nf, ocorrencia_codigo_nf,
                quantidade, unidade
            ) VALUES (?, ?, ?, ?, ?, 10.000, 'KG')
            """;

        // Apenas código preenchido (ordem e ocorrência NULL)
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", null, null)
        );

        // Código e ordem preenchidos, mas ocorrência NULL
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", 1, null)
        );

        // Ordem e ocorrência preenchidas, mas código NULL
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, null, 1, 1)
        );

        // Código em branco ('   ')
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "   ", 1, 1)
        );

        // Ordem zero ou negativa
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", 0, 1)
        );

        // Ocorrência zero ou negativa
        assertViolacaoCheckConstraint("chk_itens_remessa_identificacao_nf_diforcci", () ->
                jdbcTemplate.update(sql, remessaPadraoId, produtoMussarelaId, "FICT-250", 1, 0)
        );
    }

    @Test
    @DisplayName("8. Preserva restrição de quantidade positiva e integridade das chaves estrangeiras após evolução do esquema")
    void devePreservarRestricaoQuantidadeEChavesEstrangeiras() {
        // Quantidade zero deve continuar bloqueada pela constraint chk_itens_remessa_quantidade_diforcci
        assertViolacaoCheckConstraint("chk_itens_remessa_quantidade_diforcci", () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade) VALUES (?, ?, 0.000, 'KG')",
                        remessaPadraoId, produtoMussarelaId
                )
        );

        // FK produto_id inexistente
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade) VALUES (?, ?, 15.000, 'KG')",
                        remessaPadraoId, 999999L
                )
        );

        // FK remessa_id inexistente
        assertThrows(DataIntegrityViolationException.class, () ->
                jdbcTemplate.update(
                        "INSERT INTO itens_remessa (remessa_id, produto_id, quantidade, unidade) VALUES (?, ?, 15.000, 'KG')",
                        999999L, produtoMussarelaId
                )
        );
    }
}

package com.isadiforcci.remessa.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.isadiforcci.auth.config.SecurityConfig;
import com.isadiforcci.auth.controller.CsrfController;
import com.isadiforcci.auth.service.UsuarioDetailsService;
import com.isadiforcci.estoque.controller.EstoqueController;
import com.isadiforcci.estoque.service.EstoqueService;
import com.isadiforcci.remessa.service.GerenciadorPreviaAutenticadaService;
import com.isadiforcci.remessa.service.RemessaService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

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
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(classes = {
        SecurityConfig.class,
        RemessaControllerIntegrationTest.TestWebConfig.class
})
@DisplayName("Testes de Integração HTTP + Spring Security + CSRF para POST /remessas")
class RemessaControllerIntegrationTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    static class TestWebConfig {

        static final MutableClock RELOGIO = new MutableClock(Instant.parse("2026-11-18T12:00:00Z"), ZoneId.of("UTC"));
        static final InMemoryTransactionalDb DB = new InMemoryTransactionalDb();
        static GerenciadorPreviaAutenticadaService GERENCIADOR_PREVIA;

        private static final String HASH_SENHA_TESTE =
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("admin123");

        @Bean
        public UsuarioDetailsService usuarioDetailsService() {
            return new UsuarioDetailsService(null) {
                @Override
                public org.springframework.security.core.userdetails.UserDetails loadUserByUsername(String username) {
                    if ("admin@diforcci.test".equalsIgnoreCase(username)
                            || "admin@diforcci.com".equalsIgnoreCase(username)) {
                        return User.withUsername(username)
                                .password(HASH_SENHA_TESTE)
                                .roles("ADMIN")
                                .build();
                    }
                    throw new org.springframework.security.core.userdetails.UsernameNotFoundException(
                            "Usuário não encontrado"
                    );
                }
            };
        }

        @Bean
        public GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService() {
            GERENCIADOR_PREVIA = new GerenciadorPreviaAutenticadaService(
                    RELOGIO,
                    GerenciadorPreviaAutenticadaService.EXPIRACAO_PADRAO
            );
            return GERENCIADOR_PREVIA;
        }

        @Bean
        public RemessaService remessaService(GerenciadorPreviaAutenticadaService gerenciador) {
            DataSource ds = DB.createDataSource();
            JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);

            RemessaService target = new RemessaService(jdbcTemplate, gerenciador);
            TransactionInterceptor txInterceptor = new TransactionInterceptor(
                    txManager,
                    new AnnotationTransactionAttributeSource()
            );

            ProxyFactory proxyFactory = new ProxyFactory(target);
            proxyFactory.setProxyTargetClass(true);
            proxyFactory.addAdvice(txInterceptor);
            return (RemessaService) proxyFactory.getProxy();
        }

        @Bean
        public RemessaController remessaController(RemessaService remessaService) {
            return new RemessaController(remessaService);
        }

        @Bean
        public CsrfController csrfController() {
            return new CsrfController();
        }

        @Bean
        public EstoqueService estoqueService() {
            DataSource ds = DB.createDataSource();
            return new EstoqueService(new JdbcTemplate(ds));
        }

        @Bean
        public EstoqueController estoqueController(EstoqueService estoqueService) {
            return new EstoqueController(estoqueService);
        }
    }

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp(WebApplicationContext wac) {
        TestWebConfig.RELOGIO.setInstant(Instant.parse("2026-11-18T12:00:00Z"));
        TestWebConfig.DB.reset();
        TestWebConfig.DB.cadastrarProduto(5L, "Queijo Mussarela", "250", "KG");
        TestWebConfig.DB.cadastrarProduto(16L, "Nata 300g", "500", "UN");

        this.mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private MockHttpSession criarSessaoAutenticada(String role) {
        MockHttpSession session = new MockHttpSession();
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "admin@diforcci.com",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext securityContext = new SecurityContextImpl(auth);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext);
        return session;
    }

    private record DadosCsrf(String headerName, String token) {
    }

    private DadosCsrf obterTokenCsrfReal(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get("/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new DadosCsrf(json.get("headerName").asText(), json.get("token").asText());
    }

    private String registrarPreviaValidaNaSessao(MockHttpSession session) {
        return TestWebConfig.GERENCIADOR_PREVIA.registrarPrevia(session.getId(), List.of(
                Map.of("codigo", "250", "unidade", "KG", "quantidade", new BigDecimal("120.500")),
                Map.of("codigo", "500", "unidade", "UN", "quantidade", new BigDecimal("40.000"))
        ));
    }

    private String montarPayloadValido(String previaId, String numero) {
        return """
            {
              "previaId": "%s",
              "numero": "%s",
              "dataRecebimento": "2026-11-18",
              "origem": "LATICINIOS ALTO ALEGRE",
              "observacoes": "Recebimento conferido",
              "itens": [
                {
                  "codigoFabrica": "250",
                  "produtoId": 5,
                  "quantidade": 120.500,
                  "unidade": "KG"
                },
                {
                  "codigoFabrica": "500",
                  "produtoId": 16,
                  "quantidade": 40.000,
                  "unidade": "UN"
                }
              ]
            }
            """.formatted(previaId, numero);
    }

    @Test
    @DisplayName("Bloqueia POST /remessas sem token CSRF com HTTP 403 Forbidden")
    void deveBloquearPostRemessasSemTokenCsrf() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        String previaId = registrarPreviaValidaNaSessao(session);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isForbidden());

        assertTrue(TestWebConfig.DB.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Bloqueia POST /remessas com token CSRF inválido com HTTP 403 Forbidden")
    void deveBloquearPostRemessasComTokenCsrfInvalido() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), "token-csrf-invalido-adulterado")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isForbidden());

        assertTrue(TestWebConfig.DB.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Bloqueia POST /remessas sem usuário autenticado com HTTP 401 Unauthorized e JSON de sessão expirada")
    void deveBloquearPostRemessasSemAutenticacao() throws Exception {
        MockHttpSession sessionNaoAutenticada = new MockHttpSession();
        DadosCsrf csrf = obterTokenCsrfReal(sessionNaoAutenticada);
        String previaId = registrarPreviaValidaNaSessao(sessionNaoAutenticada);

        mockMvc.perform(post("/remessas")
                        .session(sessionNaoAutenticada)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.erro").value(SecurityConfig.MENSAGEM_SESSAO_EXPIRADA));

        assertTrue(TestWebConfig.DB.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Fase 4.9D.1: Diferencia acesso anônimo a página protegida (302 para /login.html) de chamadas às APIs (401 JSON), login válido, credenciais inválidas, logout e consulta de estoque vazio")
    void deveValidarFluxoCompletoDeAutenticacaoSessaoExpiradaLogoutEEstoqueVazio() throws Exception {
        // 1. Acesso anônimo à página administrativa (/admin.html) -> Redireciona 302 para /login.html
        mockMvc.perform(get("/admin.html"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login.html"));

        // 2. Acesso anônimo / sessão expirada às APIs (/remessas, /remessas/pdf/previa, /produtos, /estoque) -> HTTP 401 com JSON
        for (String endpointGet : List.of("/remessas", "/produtos", "/estoque")) {
            mockMvc.perform(get(endpointGet))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.erro").value(SecurityConfig.MENSAGEM_SESSAO_EXPIRADA));
        }

        MockHttpSession sessaoExpirada = new MockHttpSession();
        DadosCsrf csrfAnon = obterTokenCsrfReal(sessaoExpirada);
        mockMvc.perform(post("/remessas/pdf/previa")
                        .session(sessaoExpirada)
                        .header(csrfAnon.headerName(), csrfAnon.token()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.erro").value(SecurityConfig.MENSAGEM_SESSAO_EXPIRADA));

        // 3. Login com credenciais inválidas -> Redireciona para /login.html?error
        MockHttpSession sessaoLoginFalho = new MockHttpSession();
        DadosCsrf csrfLoginFalho = obterTokenCsrfReal(sessaoLoginFalho);
        mockMvc.perform(post("/login")
                        .session(sessaoLoginFalho)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "admin@diforcci.test")
                        .param("password", "senha-incorreta")
                        .param("_csrf", csrfLoginFalho.token()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login.html?error"));

        // 4. Login administrativo válido -> Redireciona para /admin.html
        MockHttpSession sessaoLoginValido = new MockHttpSession();
        DadosCsrf csrfLoginValido = obterTokenCsrfReal(sessaoLoginValido);
        mockMvc.perform(post("/login")
                        .session(sessaoLoginValido)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("username", "admin@diforcci.test")
                        .param("password", "admin123")
                        .param("_csrf", csrfLoginValido.token()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin.html"));

        // 5. Consulta de estoque vazio autenticado -> HTTP 200 OK com array JSON vazio []
        MockHttpSession sessaoAdmin = criarSessaoAutenticada("ADMIN");
        mockMvc.perform(get("/estoque").session(sessaoAdmin))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("[]"));

        // 6. Logout com CSRF -> Redireciona para /login.html?logout
        DadosCsrf csrfLogout = obterTokenCsrfReal(sessaoAdmin);
        mockMvc.perform(post("/logout")
                        .session(sessaoAdmin)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("_csrf", csrfLogout.token()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login.html?logout"));

        // 7. Fase 5: Proteção de POST /remessas/{id}/conferir-entrada com 401 (sem sessão), 403 (sem CSRF / sem ROLE_ADMIN) e 400 (validação DTO)
        MockHttpSession sessaoAnon5 = new MockHttpSession();
        DadosCsrf csrfAnon5 = obterTokenCsrfReal(sessaoAnon5);
        mockMvc.perform(post("/remessas/1/conferir-entrada")
                        .session(sessaoAnon5)
                        .header(csrfAnon5.headerName(), csrfAnon5.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itens\":[]}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.erro").value(SecurityConfig.MENSAGEM_SESSAO_EXPIRADA));

        MockHttpSession sessaoAdmin5 = criarSessaoAutenticada("ADMIN");
        mockMvc.perform(post("/remessas/1/conferir-entrada")
                        .session(sessaoAdmin5)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itens\":[]}"))
                .andExpect(status().isForbidden());

        MockHttpSession sessaoUser5 = criarSessaoAutenticada("USER");
        DadosCsrf csrfUser5 = obterTokenCsrfReal(sessaoUser5);
        mockMvc.perform(post("/remessas/1/conferir-entrada")
                        .session(sessaoUser5)
                        .header(csrfUser5.headerName(), csrfUser5.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itens\":[]}"))
                .andExpect(status().isForbidden());

        DadosCsrf csrfAdmin5 = obterTokenCsrfReal(sessaoAdmin5);
        mockMvc.perform(post("/remessas/1/conferir-entrada")
                        .session(sessaoAdmin5)
                        .header(csrfAdmin5.headerName(), csrfAdmin5.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itens\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro", containsString("obrigatória")));
    }

    @Test
    @DisplayName("Bloqueia POST /remessas quando usuário não possui ROLE_ADMIN com HTTP 403 Forbidden")
    void deveBloquearPostRemessasParaUsuarioSemRoleAdmin() throws Exception {
        MockHttpSession sessionUser = criarSessaoAutenticada("USER");
        DadosCsrf csrf = obterTokenCsrfReal(sessionUser);
        String previaId = registrarPreviaValidaNaSessao(sessionUser);

        mockMvc.perform(post("/remessas")
                        .session(sessionUser)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isForbidden());

        assertTrue(TestWebConfig.DB.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Salva remessa com sucesso em POST /remessas retornando HTTP 201 Created")
    void deveSalvarRemessaComSucessoRetornando201Created() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.numero").value("0058334"))
                .andExpect(jsonPath("$.data_recebimento").value("2026-11-18"))
                .andExpect(jsonPath("$.dataRecebimento").value("2026-11-18"))
                .andExpect(jsonPath("$.origem").value("LATICINIOS ALTO ALEGRE"))
                .andExpect(jsonPath("$.status").value("PENDENTE"))
                .andExpect(jsonPath("$.total_itens").value(2))
                .andExpect(jsonPath("$.totalItens").value(2));

        assertEquals(1, TestWebConfig.DB.remessasCommitadas.size());
        assertEquals(2, TestWebConfig.DB.itensCommitados.size());
        assertEquals(0, TestWebConfig.DB.escritasEstoqueDetectadas);
    }

    @Test
    @DisplayName("Ignora sessionId enviado pelo cliente no JSON ou header e valida exclusivamente a HttpSession real")
    void deveIgnorarSessionIdEnviadoPeloCliente() throws Exception {
        MockHttpSession sessaoLegitima = criarSessaoAutenticada("ADMIN");
        MockHttpSession sessaoAtacante = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrfAtacante = obterTokenCsrfReal(sessaoAtacante);
        String previaIdDaSessaoLegitima = registrarPreviaValidaNaSessao(sessaoLegitima);

        String payloadComSessionIdFalso = """
            {
              "sessionId": "%s",
              "previaId": "%s",
              "numero": "0058334",
              "dataRecebimento": "2026-11-18",
              "origem": "LATICINIOS ALTO ALEGRE",
              "itens": [
                { "codigoFabrica": "250", "produtoId": 5, "quantidade": 120.500, "unidade": "KG" },
                { "codigoFabrica": "500", "produtoId": 16, "quantidade": 40.000, "unidade": "UN" }
              ]
            }
            """.formatted(sessaoLegitima.getId(), previaIdDaSessaoLegitima);

        mockMvc.perform(post("/remessas")
                        .session(sessaoAtacante)
                        .header(csrfAtacante.headerName(), csrfAtacante.token())
                        .header("X-Session-Id", sessaoLegitima.getId())
                        .param("sessionId", sessaoLegitima.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadComSessionIdFalso))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.erro", containsString("pertence a outra sessão")));

        assertTrue(TestWebConfig.DB.remessasCommitadas.isEmpty());
    }

    @Test
    @DisplayName("Ignora status, lote e validade enviados no JSON pelo navegador, gravando PENDENTE e nulos")
    void deveIgnorarStatusLoteValidadeEnviadosNoJson() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        String payloadTentandoManipularCamposRestritos = """
            {
              "previaId": "%s",
              "numero": "0058334",
              "dataRecebimento": "2026-11-18",
              "origem": "LATICINIOS ALTO ALEGRE",
              "status": "APROVADA",
              "itens": [
                {
                  "codigoFabrica": "250",
                  "produtoId": 5,
                  "quantidade": 120.500,
                  "unidade": "KG",
                  "lote": "LOTE-FALSO-01",
                  "validade": "2029-12-31"
                },
                {
                  "codigoFabrica": "500",
                  "produtoId": 16,
                  "quantidade": 40.000,
                  "unidade": "UN",
                  "lote": "LOTE-FALSO-02",
                  "validade": "2029-12-31"
                }
              ]
            }
            """.formatted(previaId);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadTentandoManipularCamposRestritos))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDENTE"));

        assertEquals("PENDENTE", TestWebConfig.DB.remessasCommitadas.get(0).get("status"));
        assertNull(TestWebConfig.DB.itensCommitados.get(0).get("lote"));
        assertNull(TestWebConfig.DB.itensCommitados.get(0).get("validade"));
    }

    @Test
    @DisplayName("Retorna HTTP 400 para dados inválidos ou adulterados e preserva a prévia para correção")
    void deveRetornar400ParaDadosAdulteradosEPreservarPrevia() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        String payloadComQuantidadeAdulterada = """
            {
              "previaId": "%s",
              "numero": "0058334",
              "dataRecebimento": "2026-11-18",
              "origem": "LATICINIOS ALTO ALEGRE",
              "itens": [
                { "codigoFabrica": "250", "produtoId": 5, "quantidade": 999.000, "unidade": "KG" },
                { "codigoFabrica": "500", "produtoId": 16, "quantidade": 40.000, "unidade": "UN" }
              ]
            }
            """.formatted(previaId);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadComQuantidadeAdulterada))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro", containsString("diverge da quantidade extraída do PDF")));

        // A prévia continua utilizável após a rejeição da requisição inválida
        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("Retorna HTTP 409 para número duplicado ou reutilização de prévia já consumida")
    void deveRetornar409ParaNumeroDuplicadoOuPreviaConsumida() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId1 = registrarPreviaValidaNaSessao(session);

        // 1. Primeiro salvamento com sucesso
        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId1, "0058334")))
                .andExpect(status().isCreated());

        // 2. Tentativa de reutilizar a mesma prévia já consumida -> 409 Conflict
        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId1, "0058399")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.erro", containsString("já foi consumida")));

        // 3. Nova prévia tentando salvar o mesmo número de NF '0058334' -> 409 Conflict
        String previaId2 = registrarPreviaValidaNaSessao(session);
        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId2, "0058334")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.erro", containsString("0058334")));
    }

    @Test
    @DisplayName("Retorna HTTP 400 para prévia expirada ou inexistente sem expor dados sensíveis")
    void deveRetornar400ParaPreviaExpiradaOuInexistenteSemExporDadosSensiveis() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        TestWebConfig.RELOGIO.advance(Duration.ofMinutes(31));

        String respostaExpirada = mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erro", containsString("expirou")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(respostaExpirada.contains(session.getId()), "Não deve vazar o ID da sessão");
        assertFalse(respostaExpirada.contains("Exception"), "Não deve vazar stack trace");
    }

    @Test
    @DisplayName("Preserva os contratos existentes de GET /remessas e GET /remessas/{id}")
    void devePreservarContratosDeGetRemessasEGetPorId() throws Exception {
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);
        String previaId = registrarPreviaValidaNaSessao(session);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(montarPayloadValido(previaId, "0058334")))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/remessas")
                        .session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].numero").value("0058334"))
                .andExpect(jsonPath("$[0].status").value("PENDENTE"));

        mockMvc.perform(get("/remessas/1")
                        .session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.numero").value("0058334"))
                .andExpect(jsonPath("$.itens", hasSize(2)));

        mockMvc.perform(get("/remessas/999")
                        .session(session))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.erro").value("Remessa não encontrada."));
    }

    @Test
    @DisplayName("Fase 4.9B: Protege endpoints de resolução/cancelamento de divergência com CSRF, autenticação, ROLE_ADMIN e sessão")
    void deveProtegerEndpointsDeResolucaoDeDivergenciaComSegurancaCompleta() throws Exception {
        TestWebConfig.DB.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");
        MockHttpSession sessionAdmin1 = criarSessaoAutenticada("ADMIN");
        MockHttpSession sessionAdmin2 = criarSessaoAutenticada("ADMIN");
        MockHttpSession sessionUser = criarSessaoAutenticada("USER");
        DadosCsrf csrfAdmin1 = obterTokenCsrfReal(sessionAdmin1);
        DadosCsrf csrfAdmin2 = obterTokenCsrfReal(sessionAdmin2);
        DadosCsrf csrfUser = obterTokenCsrfReal(sessionUser);

        String previaId = TestWebConfig.GERENCIADOR_PREVIA.registrarPrevia(sessionAdmin1.getId(), List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000"))
        ));

        String payloadValido = """
            {
              "produtoId": 20,
              "codigoFabrica": "5080",
              "justificativa": "Fornecedor informou UN na nota fiscal, mas a quantidade 360 corresponde a KG conferidos.",
              "confirmado": true
            }
            """;

        // 1. Sem CSRF -> 403 Forbidden
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(sessionAdmin1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadValido))
                .andExpect(status().isForbidden());

        // 2. Sem ROLE_ADMIN -> 403 Forbidden
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(sessionUser)
                        .header(csrfUser.headerName(), csrfUser.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadValido))
                .andExpect(status().isForbidden());

        // 3. Outra sessão administrativa tentando resolver prévia alheia -> 403 Forbidden
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(sessionAdmin2)
                        .header(csrfAdmin2.headerName(), csrfAdmin2.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadValido))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.erro", containsString("pertence a outra sessão")));

        // 4. Sem confirmação explícita ou justificativa curta -> 400 Bad Request
        String payloadInvalido = """
            {
              "produtoId": 20,
              "codigoFabrica": "5080",
              "justificativa": "curta",
              "confirmado": false
            }
            """;
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(sessionAdmin1)
                        .header(csrfAdmin1.headerName(), csrfAdmin1.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadInvalido))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Fase 4.9B: Permite resolver, cancelar, reconfirmar e salvar remessa com divergência de unidade via HTTP")
    void deveResolverCancelarESalvarRemessaComDivergenciaDeUnidadeViaHttp() throws Exception {
        TestWebConfig.DB.cadastrarProduto(20L, "REQUEIJAO CREMOSO 1,5 KG", "5080", "KG");
        MockHttpSession session = criarSessaoAutenticada("ADMIN");
        DadosCsrf csrf = obterTokenCsrfReal(session);

        String previaId = TestWebConfig.GERENCIADOR_PREVIA.registrarPrevia(session.getId(), List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000"))
        ));

        String payloadResolucao = """
            {
              "produtoId": 20,
              "codigoFabrica": "5080",
              "justificativa": "Conferência física e fiscal: fornecedor informou UN, quantidade 360 corresponde a KG.",
              "confirmado": true
            }
            """;

        // 1. Resolve divergência via POST
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadResolucao))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DIVERGENCIA_RESOLVIDA"))
                .andExpect(jsonPath("$.divergenciaResolvida").value(true))
                .andExpect(jsonPath("$.unidadePdf").value("UN"))
                .andExpect(jsonPath("$.unidadeInternaAdotada").value("KG"))
                .andExpect(jsonPath("$.divergenciaResolvidaPor").value("admin@diforcci.com"));

        // 2. Cancela resolução via DELETE
        mockMvc.perform(delete("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(session)
                        .header(csrf.headerName(), csrf.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DIVERGENCIA_UNIDADE"))
                .andExpect(jsonPath("$.divergenciaResolvida").value(false));

        // 3. Reconfirma resolução e salva a remessa via POST /remessas
        mockMvc.perform(post("/remessas/previa/" + previaId + "/itens/1/resolucao-unidade")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadResolucao))
                .andExpect(status().isOk());

        String payloadSalvar = """
            {
              "previaId": "%s",
              "numero": "0058999",
              "dataRecebimento": "2026-11-18",
              "origem": "LATICINIOS ALTO ALEGRE",
              "observacoes": "Item 5080 com divergência de unidade resolvida",
              "itens": [
                {
                  "codigoFabrica": "5080",
                  "produtoId": 20,
                  "quantidade": 360.000,
                  "unidade": "UN"
                }
              ]
            }
            """.formatted(previaId);

        mockMvc.perform(post("/remessas")
                        .session(session)
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadSalvar))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDENTE"))
                .andExpect(jsonPath("$.divergencias_resolvidas").value(1));

        // 4. Consulta GET /remessas/1 e verifica preservação dos dados originais e corrigidos no histórico
        mockMvc.perform(get("/remessas/1").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itens[0].codigo_fabrica_original_nf").value("5080"))
                .andExpect(jsonPath("$.itens[0].ordem_item_nf").value(1))
                .andExpect(jsonPath("$.itens[0].ocorrencia_codigo_nf").value(1))
                .andExpect(jsonPath("$.itens[0].unidade").value("KG"))
                .andExpect(jsonPath("$.itens[0].unidade_original_nf").value("UN"))
                .andExpect(jsonPath("$.itens[0].divergencia_resolvida").value(1))
                .andExpect(jsonPath("$.itens[0].divergencia_resolvida_por").value("admin@diforcci.com"));
    }

    // =========================================================================
    // INFRAESTRUTURA AUXILIAR DO TESTE DE INTEGRAÇÃO
    // =========================================================================

    static final class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone;

        MutableClock(Instant initial, ZoneId zone) {
            this.instant = initial;
            this.zone = zone;
        }

        void setInstant(Instant newInstant) {
            this.instant = newInstant;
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

    static class InMemoryTransactionalDb {
        final Map<Long, Map<String, Object>> catalogoProdutos = new ConcurrentHashMap<>();
        final List<Map<String, Object>> remessasCommitadas = Collections.synchronizedList(new ArrayList<>());
        final List<Map<String, Object>> itensCommitados = Collections.synchronizedList(new ArrayList<>());
        final ThreadLocal<List<Map<String, Object>>> txRemessas = ThreadLocal.withInitial(ArrayList::new);
        final ThreadLocal<List<Map<String, Object>>> txItens = ThreadLocal.withInitial(ArrayList::new);
        final ThreadLocal<Boolean> autoCommit = ThreadLocal.withInitial(() -> true);

        final AtomicInteger seqRemessaId = new AtomicInteger(1);
        final AtomicInteger seqItemId = new AtomicInteger(100);
        int escritasEstoqueDetectadas = 0;

        void reset() {
            catalogoProdutos.clear();
            remessasCommitadas.clear();
            itensCommitados.clear();
            txRemessas.get().clear();
            txItens.get().clear();
            autoCommit.set(true);
            seqRemessaId.set(1);
            seqItemId.set(100);
            escritasEstoqueDetectadas = 0;
        }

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
                        if ("getConnection".equals(method.getName())) return createConnectionProxy();
                        if ("unwrap".equals(method.getName())) return null;
                        if ("isWrapperFor".equals(method.getName())) return false;
                        if ("equals".equals(method.getName())) return proxy == args[0];
                        if ("hashCode".equals(method.getName())) return System.identityHashCode(this);
                        return null;
                    }
            );
        }

        private Connection createConnectionProxy() {
            DatabaseMetaData meta = (DatabaseMetaData) Proxy.newProxyInstance(
                    DatabaseMetaData.class.getClassLoader(),
                    new Class<?>[]{DatabaseMetaData.class},
                    (p, m, a) -> "getDatabaseProductName".equals(m.getName()) ? "MySQL" : null
            );

            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getAutoCommit": return autoCommit.get();
                            case "setAutoCommit": autoCommit.set((Boolean) args[0]); return null;
                            case "commit":
                                synchronized (this) {
                                    remessasCommitadas.addAll(txRemessas.get());
                                    itensCommitados.addAll(txItens.get());
                                }
                                txRemessas.get().clear();
                                txItens.get().clear();
                                return null;
                            case "rollback":
                                txRemessas.get().clear();
                                txItens.get().clear();
                                return null;
                            case "close": return null;
                            case "isClosed": return false;
                            case "isReadOnly": return false;
                            case "getMetaData": return meta;
                            case "createStatement": return createStatementProxy();
                            case "prepareStatement": return createPreparedStatementProxy((String) args[0]);
                            case "equals": return proxy == args[0];
                            case "hashCode": return System.identityHashCode(proxy);
                            default: return null;
                        }
                    }
            );
        }

        private java.sql.Statement createStatementProxy() {
            return (java.sql.Statement) Proxy.newProxyInstance(
                    java.sql.Statement.class.getClassLoader(),
                    new Class<?>[]{java.sql.Statement.class},
                    (proxy, method, args) -> {
                        if ("executeQuery".equals(method.getName())) {
                            return executarConsulta((String) args[0], Collections.emptyMap());
                        }
                        if ("close".equals(method.getName())) {
                            return null;
                        }
                        return null;
                    }
            );
        }

        private PreparedStatement createPreparedStatementProxy(String sql) {
            String sqlUpper = sql.trim().toUpperCase();
            boolean isEscrita = sqlUpper.startsWith("INSERT") || sqlUpper.startsWith("UPDATE") || sqlUpper.startsWith("DELETE");
            if (isEscrita && (sqlUpper.contains("ESTOQUE") || sqlUpper.contains("MOVIMENTAC")
                    || sqlUpper.contains("LOTES_REMESSA") || sqlUpper.contains("UPDATE PRODUTOS"))) {
                escritasEstoqueDetectadas++;
            }

            Map<Integer, Object> params = new HashMap<>();
            List<Map<String, Object>> generatedKeys = new ArrayList<>();

            return (PreparedStatement) Proxy.newProxyInstance(
                    PreparedStatement.class.getClassLoader(),
                    new Class<?>[]{PreparedStatement.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "setString":
                            case "setLong":
                            case "setInt":
                            case "setDate":
                            case "setTimestamp":
                            case "setBoolean":
                            case "setBigDecimal":
                            case "setObject":
                                params.put((Integer) args[0], args[1]);
                                return null;
                            case "setNull":
                                params.put((Integer) args[0], null);
                                return null;
                            case "executeQuery":
                                return executarConsulta(sql, params);
                            case "executeUpdate":
                                return executarUpdate(sql, params, generatedKeys);
                            case "getGeneratedKeys":
                                return createResultSet(generatedKeys);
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
                long count = remessasCommitadas.stream().filter(r -> numero.equals(r.get("numero"))).count()
                        + txRemessas.get().stream().filter(r -> numero.equals(r.get("numero"))).count();
                return createResultSet(List.of(Map.of("count", (int) count)));
            }
            if (sqlNorm.contains("FROM PRODUTOS")) {
                Long id = ((Number) params.get(1)).longValue();
                Map<String, Object> prod = catalogoProdutos.get(id);
                return createResultSet(prod != null ? List.of(prod) : Collections.emptyList());
            }
            if (sqlNorm.contains("FROM REMESSAS") && sqlNorm.contains("WHERE ID = ?")) {
                Long id = ((Number) params.get(1)).longValue();
                return createResultSet(remessasCommitadas.stream()
                        .filter(r -> Objects.equals(((Number) r.get("id")).longValue(), id))
                        .toList());
            }
            if (sqlNorm.contains("FROM REMESSAS")) {
                return createResultSet(new ArrayList<>(remessasCommitadas));
            }
            if (sqlNorm.contains("FROM ITENS_REMESSA")) {
                Long remessaId = ((Number) params.get(1)).longValue();
                return createResultSet(itensCommitados.stream()
                        .filter(i -> Objects.equals(((Number) i.get("remessa_id")).longValue(), remessaId))
                        .toList());
            }
            return createResultSet(Collections.emptyList());
        }

        private int executarUpdate(
                String sql,
                Map<Integer, Object> params,
                List<Map<String, Object>> generatedKeys) throws SQLIntegrityConstraintViolationException {

            String sqlNorm = sql.toUpperCase();
            if (sqlNorm.contains("INSERT INTO REMESSAS")) {
                String numero = (String) params.get(1);
                boolean duplicado = remessasCommitadas.stream().anyMatch(r -> numero.equals(r.get("numero")))
                        || txRemessas.get().stream().anyMatch(r -> numero.equals(r.get("numero")));
                if (duplicado) {
                    throw new SQLIntegrityConstraintViolationException(
                            "Duplicate entry '" + numero + "' for key 'remessas.numero'", "23000", 1062
                    );
                }

                long id = seqRemessaId.getAndIncrement();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("numero", numero);
                row.put("data_recebimento", params.get(2) != null ? params.get(2).toString() : null);
                row.put("origem", params.get(3));
                row.put("observacoes", params.get(4));
                row.put("status", params.get(5));

                if (autoCommit.get()) remessasCommitadas.add(row);
                else txRemessas.get().add(row);

                generatedKeys.add(Map.of("GENERATED_KEY", id));
                return 1;
            }
            if (sqlNorm.contains("INSERT INTO ITENS_REMESSA")) {
                long itemId = seqItemId.getAndIncrement();
                Long prodId = ((Number) params.get(2)).longValue();
                Map<String, Object> prod = catalogoProdutos.get(prodId);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", itemId);
                row.put("remessa_id", params.get(1));
                row.put("produto_id", prodId);
                if (sqlNorm.contains("CODIGO_FABRICA_ORIGINAL_NF")) {
                    row.put("codigo_fabrica", params.get(3) != null ? params.get(3) : (prod != null ? prod.get("codigo_fabrica") : null));
                    row.put("codigo_fabrica_original_nf", params.get(3));
                    row.put("ordem_item_nf", params.get(4));
                    row.put("ocorrencia_codigo_nf", params.get(5));
                    row.put("produto_nome", prod != null ? prod.get("nome") : null);
                    row.put("quantidade", params.get(6));
                    row.put("unidade", params.get(7));
                    row.put("unidade_original_nf", params.get(8));
                    row.put("divergencia_resolvida", params.get(9));
                    row.put("justificativa_divergencia", params.get(10));
                    row.put("divergencia_resolvida_por", params.get(11));
                    row.put("data_resolucao_divergencia", params.get(12));
                    row.put("lote", params.get(13));
                    row.put("validade", params.get(14));
                } else {
                    row.put("codigo_fabrica", prod != null ? prod.get("codigo_fabrica") : null);
                    row.put("produto_nome", prod != null ? prod.get("nome") : null);
                    row.put("quantidade", params.get(3));
                    row.put("unidade", params.get(4));
                    row.put("lote", params.get(5));
                    row.put("validade", params.get(6));
                }

                if (autoCommit.get()) itensCommitados.add(row);
                else txItens.get().add(row);
                return 1;
            }
            return 0;
        }

        private ResultSet createResultSet(List<Map<String, Object>> rows) {
            List<String> cols = rows.isEmpty() ? List.of("c") : new ArrayList<>(rows.get(0).keySet());
            ResultSetMetaData rsMeta = (ResultSetMetaData) Proxy.newProxyInstance(
                    ResultSetMetaData.class.getClassLoader(),
                    new Class<?>[]{ResultSetMetaData.class},
                    (p, m, a) -> {
                        if ("getColumnCount".equals(m.getName())) return cols.size();
                        if ("getColumnLabel".equals(m.getName()) || "getColumnName".equals(m.getName())) {
                            return cols.get(((Integer) a[0]) - 1);
                        }
                        return null;
                    }
            );

            int[] cursor = {-1};
            Object[] lastVal = {null};

            return (ResultSet) Proxy.newProxyInstance(
                    ResultSet.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "next":
                                cursor[0]++;
                                return cursor[0] < rows.size();
                            case "getMetaData":
                                return rsMeta;
                            case "getObject":
                                lastVal[0] = (args[0] instanceof Integer i)
                                        ? rows.get(cursor[0]).get(cols.get(i - 1))
                                        : rows.get(cursor[0]).get((String) args[0]);
                                return lastVal[0];
                            case "getInt":
                                lastVal[0] = rows.get(cursor[0]).get(cols.get(((Integer) args[0]) - 1));
                                return lastVal[0] == null ? 0 : ((Number) lastVal[0]).intValue();
                            case "getLong":
                                lastVal[0] = rows.get(cursor[0]).get(cols.get(((Integer) args[0]) - 1));
                                return lastVal[0] == null ? 0L : ((Number) lastVal[0]).longValue();
                            case "wasNull":
                                return lastVal[0] == null;
                            case "close":
                                return null;
                            default:
                                return null;
                        }
                    }
            );
        }
    }
}

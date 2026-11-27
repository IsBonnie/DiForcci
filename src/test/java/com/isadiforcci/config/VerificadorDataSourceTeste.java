package com.isadiforcci.config;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Guardião de inicialização para testes que utilizam DataSource.
 *
 * Intercepta o bean DataSource no momento de sua criação no container Spring
 * (antes que EntityManagerFactory, JdbcTemplate, inicializadores SQL ou métodos
 * @BeforeAll/@BeforeEach possam utilizá-lo) e rejeita imediatamente qualquer
 * conexão cujo schema ativo não seja estritamente 'diforcci_test'.
 */
@TestConfiguration
public class VerificadorDataSourceTeste implements BeanPostProcessor, EnvironmentAware {

    public static final String SCHEMA_TESTE_OBRIGATORIO = "diforcci_test";
    public static final String SCHEMA_OPERACIONAL_PROIBIDO = "diforcci";
    public static final String PERFIL_TESTE_OBRIGATORIO = "test";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (!(bean instanceof DataSource dataSource)) {
            return bean;
        }

        validarPerfilDeTesteAtivo(environment);
        garantirConexaoExclusivaDeTeste(dataSource);
        return criarProxyDataSourceProtegido(dataSource);
    }

    /**
     * Verifica que o perfil 'test' está ativo no Environment do Spring.
     */
    public static void validarPerfilDeTesteAtivo(Environment env) {
        if (env == null) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: Environment do Spring ausente ao validar DataSource de testes."
            );
        }
        List<String> perfisAtivos = Arrays.asList(env.getActiveProfiles());
        if (!perfisAtivos.contains(PERFIL_TESTE_OBRIGATORIO)) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: Testes com DataSource exigem o perfil '"
                            + PERFIL_TESTE_OBRIGATORIO + "' ativo. Perfis encontrados: " + perfisAtivos
            );
        }
    }

    /**
     * Valida fisicamente a conexão fornecida pelo DataSource antes de qualquer escrita,
     * exigindo que o catalog, SELECT DATABASE() e a URL JDBC apontem exclusivamente
     * para 'diforcci_test' e nunca para o banco operacional 'diforcci'.
     */
    public static void garantirConexaoExclusivaDeTeste(DataSource dataSource) {
        if (dataSource == null) {
            throw new IllegalStateException("BLOQUEIO DE SEGURANÇA: DataSource de testes é nulo.");
        }

        try (Connection connection = dataSource.getConnection()) {
            validarConexaoAtiva(connection, true);
        } catch (SQLException ex) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: Falha ao inspecionar conexão do DataSource de testes.", ex
            );
        }
    }

    private static void validarConexaoAtiva(Connection connection, boolean executarConsultaSql) throws SQLException {
        if (connection == null) {
            throw new IllegalStateException("BLOQUEIO DE SEGURANÇA: Conexão retornada pelo DataSource é nula.");
        }

        String catalog = connection.getCatalog();
        if (SCHEMA_OPERACIONAL_PROIBIDO.equalsIgnoreCase(catalog)) {
            throw new IllegalStateException(
                    "BLOQUEIO CRÍTICO DE SEGURANÇA: Conexão aponta para o schema operacional '"
                            + SCHEMA_OPERACIONAL_PROIBIDO + "'! Execução abortada imediatamente."
            );
        }
        if (!SCHEMA_TESTE_OBRIGATORIO.equalsIgnoreCase(catalog)) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: O catalog da conexão ('" + catalog
                            + "') não corresponde ao schema exclusivo de testes '" + SCHEMA_TESTE_OBRIGATORIO + "'."
            );
        }

        DatabaseMetaData metaData = connection.getMetaData();
        String url = metaData != null ? metaData.getURL() : null;
        if (!isUrlJdbcExclusivaDeTeste(url)) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: A URL JDBC ('" + url
                            + "') não aponta exclusivamente para '/" + SCHEMA_TESTE_OBRIGATORIO + "'."
            );
        }

        String usuarioConectado = metaData != null ? metaData.getUserName() : null;
        if (usuarioConectado != null && usuarioConectado.toLowerCase(Locale.ROOT).startsWith("root")) {
            throw new IllegalStateException(
                    "BLOQUEIO DE SEGURANÇA: Testes não podem utilizar a conta administrativa 'root'. "
                            + "Utilize exclusivamente o usuário restrito de testes."
            );
        }

        if (executarConsultaSql) {
            try (Statement stmt = connection.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT DATABASE(), CURRENT_USER()")) {

                if (!rs.next()) {
                    throw new IllegalStateException(
                            "BLOQUEIO DE SEGURANÇA: SELECT DATABASE() não retornou resultado."
                    );
                }

                String dbAtivo = rs.getString(1);
                String currentUser = rs.getString(2);

                if (SCHEMA_OPERACIONAL_PROIBIDO.equalsIgnoreCase(dbAtivo)
                        || !SCHEMA_TESTE_OBRIGATORIO.equalsIgnoreCase(dbAtivo)) {
                    throw new IllegalStateException(
                            "BLOQUEIO CRÍTICO DE SEGURANÇA: SELECT DATABASE() retornou '" + dbAtivo
                                    + "'. Somente '" + SCHEMA_TESTE_OBRIGATORIO + "' é permitido!"
                    );
                }

                if (currentUser != null && currentUser.toLowerCase(Locale.ROOT).startsWith("root@")) {
                    throw new IllegalStateException(
                            "BLOQUEIO DE SEGURANÇA: CURRENT_USER() retornou conta administrativa '"
                                    + currentUser + "'. Utilize o usuário restrito de testes."
                    );
                }
            }
        }
    }

    static boolean isUrlJdbcExclusivaDeTeste(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String semParametros = url.trim();
        int idxQuery = semParametros.indexOf('?');
        if (idxQuery >= 0) {
            semParametros = semParametros.substring(0, idxQuery);
        }
        String lower = semParametros.toLowerCase(Locale.ROOT);
        return lower.endsWith("/" + SCHEMA_TESTE_OBRIGATORIO);
    }

    /**
     * Envolve o DataSource em um proxy defensivo que revalida o catalog e a URL
     * em toda chamada a getConnection() e impede troca de catalog via setCatalog().
     */
    public static DataSource criarProxyDataSourceProtegido(DataSource delegate) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    try {
                        if ("getConnection".equals(method.getName())) {
                            Connection conn = (Connection) method.invoke(delegate, args);
                            validarConexaoAtiva(conn, false);
                            return criarProxyConnectionProtegida(conn);
                        }
                        return method.invoke(delegate, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getTargetException();
                    }
                }
        );
    }

    private static Connection criarProxyConnectionProtegida(Connection delegate) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("setCatalog".equals(method.getName()) && args != null && args.length == 1) {
                        String novoCatalog = (String) args[0];
                        if (!SCHEMA_TESTE_OBRIGATORIO.equalsIgnoreCase(novoCatalog)) {
                            throw new SQLException(
                                    "BLOQUEIO DE SEGURANÇA: Proibido alterar catalog da conexão de testes para '"
                                            + novoCatalog + "'."
                            );
                        }
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getTargetException();
                    }
                }
        );
    }
}

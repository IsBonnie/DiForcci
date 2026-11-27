package com.isadiforcci.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Testes da trava de segurança VerificadorDataSourceTeste")
class VerificadorDataSourceTesteTest {

    @Test
    @DisplayName("Aceita DataSource conectado exclusivamente a diforcci_test com perfil test e usuário restrito")
    void deveAceitarDataSourceExclusivoDeTeste() throws Exception {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("test");

        DataSource dsValido = criarDataSourceSimulado(
                "diforcci_test",
                "diforcci_test",
                "jdbc:mysql://localhost:3306/diforcci_test?useSSL=false",
                "diforcci_test_user@localhost"
        );

        VerificadorDataSourceTeste verificador = new VerificadorDataSourceTeste();
        verificador.setEnvironment(env);

        Object postProcessed = verificador.postProcessAfterInitialization(dsValido, "dataSource");
        assertNotNull(postProcessed);
        assertInstanceOf(DataSource.class, postProcessed);

        DataSource dsProtegido = (DataSource) postProcessed;
        try (Connection conn = dsProtegido.getConnection()) {
            assertEquals("diforcci_test", conn.getCatalog());
            SQLException exTroca = assertThrows(
                    SQLException.class,
                    () -> conn.setCatalog("diforcci")
            );
            assertTrue(exTroca.getMessage().contains("Proibido alterar catalog"));
        }
    }

    @Test
    @DisplayName("Rejeita imediatamente DataSource apontando para o schema operacional diforcci")
    void deveRejeitarSchemaOperacionalDiforcci() {
        DataSource dsOperacional = criarDataSourceSimulado(
                "diforcci",
                "diforcci",
                "jdbc:mysql://localhost:3306/diforcci",
                "diforcci_test_user@localhost"
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> VerificadorDataSourceTeste.garantirConexaoExclusivaDeTeste(dsOperacional)
        );
        assertTrue(ex.getMessage().contains("diforcci"));
    }

    @Test
    @DisplayName("Rejeita DataSource quando SELECT DATABASE() retorna diforcci mesmo com catalog diforcci_test")
    void deveRejeitarQuandoSelectDatabaseRetornarDiforcci() {
        DataSource dsInconsistente = criarDataSourceSimulado(
                "diforcci_test",
                "diforcci",
                "jdbc:mysql://localhost:3306/diforcci_test",
                "diforcci_test_user@localhost"
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> VerificadorDataSourceTeste.garantirConexaoExclusivaDeTeste(dsInconsistente)
        );
        assertTrue(ex.getMessage().contains("SELECT DATABASE()"));
    }

    @Test
    @DisplayName("Rejeita DataSource quando a URL JDBC não termina em /diforcci_test")
    void deveRejeitarUrlJdbcInvalida() {
        DataSource dsUrlErrada = criarDataSourceSimulado(
                "diforcci_test",
                "diforcci_test",
                "jdbc:mysql://localhost:3306/diforcci",
                "diforcci_test_user@localhost"
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> VerificadorDataSourceTeste.garantirConexaoExclusivaDeTeste(dsUrlErrada)
        );
        assertTrue(ex.getMessage().contains("URL JDBC"));
    }

    @Test
    @DisplayName("Rejeita DataSource quando a conexão utiliza a conta administrativa root")
    void deveRejeitarConexaoComUsuarioRoot() {
        DataSource dsRoot = criarDataSourceSimulado(
                "diforcci_test",
                "diforcci_test",
                "jdbc:mysql://localhost:3306/diforcci_test",
                "root@localhost"
        );

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> VerificadorDataSourceTeste.garantirConexaoExclusivaDeTeste(dsRoot)
        );
        assertTrue(ex.getMessage().contains("root"));
    }

    @Test
    @DisplayName("Rejeita inicialização quando o perfil 'test' não está ativo")
    void deveRejeitarQuandoPerfilTestNaoEstiverAtivo() {
        MockEnvironment envPadrao = new MockEnvironment();
        DataSource dsValido = criarDataSourceSimulado(
                "diforcci_test",
                "diforcci_test",
                "jdbc:mysql://localhost:3306/diforcci_test",
                "diforcci_test_user@localhost"
        );

        VerificadorDataSourceTeste verificador = new VerificadorDataSourceTeste();
        verificador.setEnvironment(envPadrao);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> verificador.postProcessAfterInitialization(dsValido, "dataSource")
        );
        assertTrue(ex.getMessage().contains("perfil 'test'"));
    }

    private DataSource criarDataSourceSimulado(
            String catalog,
            String selectDatabaseResult,
            String urlJdbc,
            String currentUser) {

        ResultSet rsProxy = (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (p, m, a) -> {
                    if ("next".equals(m.getName())) return true;
                    if ("getString".equals(m.getName()) && Integer.valueOf(1).equals(a[0])) return selectDatabaseResult;
                    if ("getString".equals(m.getName()) && Integer.valueOf(2).equals(a[0])) return currentUser;
                    return null;
                }
        );

        Statement stmtProxy = (Statement) Proxy.newProxyInstance(
                Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class},
                (p, m, a) -> {
                    if ("executeQuery".equals(m.getName())) return rsProxy;
                    return null;
                }
        );

        DatabaseMetaData metaProxy = (DatabaseMetaData) Proxy.newProxyInstance(
                DatabaseMetaData.class.getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class},
                (p, m, a) -> {
                    if ("getURL".equals(m.getName())) return urlJdbc;
                    if ("getUserName".equals(m.getName())) return currentUser;
                    return null;
                }
        );

        Connection connProxy = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (p, m, a) -> {
                    if ("getCatalog".equals(m.getName())) return catalog;
                    if ("getMetaData".equals(m.getName())) return metaProxy;
                    if ("createStatement".equals(m.getName())) return stmtProxy;
                    return null;
                }
        );

        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (p, m, a) -> {
                    if ("getConnection".equals(m.getName())) return connProxy;
                    return null;
                }
        );
        
    }
}

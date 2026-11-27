package com.isadiforcci.remessa.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InterpretadorRemessaServiceTest {

    private final InterpretadorRemessaService interpretador = new InterpretadorRemessaService();

    @Test
    void reconheceCamposReordenadosSemUsarEmbalagemPrecoOuLote() {
        assertItens(interpretador, """
                DADOS DO PRODUTO, SERVIÇOS
                5 QKU 04061010 1.222,400 25,000000 30.560,0 3.667,20 12,00
                LGE LIJOOT MUSSARELA ALTO ALEGRE 4 000 6905 KG 0 30.560,00 0,00 0,00
                LOTE: 011126 - 24,250
                2 79
                16 NATA 300GR 04022130 000 6905 UN 96,000
                """, "5 KG 1222.400;16 UN 96.000");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DESCRICAO 000 6905 KG\nDESCRICAO 000 6905 UN",
            "DESCRICAO 000 6905 KG\nDESCRICAO 000 6905 KG",
            "OUTRO NCM 04061090 288,000 15,000000\nDESCRICAO 000 6905 KG"
    })
    void rejeitaCamposReordenadosAmbiguos(String continuacao) {
        assertItens(interpretador, "DADOS DO PRODUTO, SERVIÇOS\n"
                + "5 QUEIJO 04061010 1.222,400 25,000000\n" + continuacao, "");
    }

    @Test
    void rejeitaDuasQuantidadesLigadasANcmNaLinhaInicial() {
        assertItens(interpretador, """
                DADOS DO PRODUTO, SERVIÇOS
                5 QUEIJO 04061010 1.222,400 25,000000 04061090 288,000 15,000000
                DESCRICAO 000 6905 KG
                """, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "5 QUEIJO 4 KG 25,000000",
            "5 QUEIJO 04061010 25,00 30.560,00",
            "5 QUEIJO 04061010 1.222,400",
            "5 QUEIJO 04061010 1.222,400 25,0000007"
    })
    void naoDeduzQuantidadeDeCamposIncompletos(String primeiraLinha) {
        assertItens(interpretador, "DADOS DO PRODUTO, SERVIÇOS\n" + primeiraLinha
                + "\nDESCRICAO 000 6905 KG\nLOTE: 011126 - 24,250", "");
    }

    @Test
    void alternativaNaoUsaUnidadeDoProdutoSeguinte() {
        assertItens(interpretador, """
                DADOS DO PRODUTO, SERVIÇOS
                5 QUEIJO 04061010 1.222,400 25,000000
                16 NATA
                DESCRICAO 000 6905 UN
                """, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CÁLCULO DO ISSQN", "DADOS ADICIONAIS", "DADOS DO PRODUTO, SERVIÇOS"})
    void alternativaRespeitaLimitesDaSecao(String limite) {
        assertItens(interpretador, "DADOS DO PRODUTO, SERVIÇOS\n"
                + "5 QUEIJO 04061010 1.222,400 25,000000\n" + limite
                + "\nDESCRICAO 000 6905 KG", "");
    }

    @Test
    void preservaPrioridadeDoFormatoPrincipal() {
        assertItens(interpretador, """
                DADOS DO PRODUTO, SERVIÇOS
                5 QUEIJO 04061010 1.222,400 25,000000
                DESCRICAO 04061010 000 6905 KG 1.222,400
                """, "5 KG 1222.400");
    }

    @Test
    void encontraCamposDistantesSemTratarFragmentosNumericosComoProdutos() {
        String texto = """
                DADOS DO PRODUTO, SERVIÇOS
                5080 REQUEIJAO
                I
                -
                J
                -
                A
                2 79
                O CREMOSO 1,5 KG
                LOTE:
                04061090 000 6905 UN 360,000
                DADOS ADICIONAIS
                """;

        assertItens(interpretador, texto, "5080 UN 360.000");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void produtoSemCamposNaoRecebeCamposDoSeguinte(boolean camposNaMesmaLinha) {
        String seguinte = camposNaMesmaLinha
                ? "12 QUEIJO 04061010 000 6905 KG 1.100,000"
                : "12 QUEIJO\nDESCRICAO CONTINUADA\n04061010 000 6905 KG 1.100,000";

        assertItens(interpretador,
                "DADOS DO PRODUTO, SERVIÇOS\n11 MANTEIGA SEM CAMPOS\n" + seguinte,
                "12 KG 1100.000");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CÁLCULO DO ISSQN", "DADOS ADICIONAIS", "DADOS DO PRODUTO, SERVIÇOS"})
    void naoBuscaCamposAlemDoLimiteDaSecao(String limite) {
        assertItens(interpretador,
                "DADOS DO PRODUTO, SERVIÇOS\n11 MANTEIGA\n" + limite
                        + "\n04051000 000 6905 KG 300,000",
                "");
    }

    @Test
    void retomaProdutosNaPaginaSeguinte() {
        assertItens(interpretador, """
                DADOS DO PRODUTO, SERVIÇOS
                11 MANTEIGA 5KG 04051000 000 6905 KG 300,000
                CÁLCULO DO ISSQN
                DADOS ADICIONAIS
                CABECALHO DA PAGINA SEGUINTE
                DADOS DO PRODUTO, SERVIÇOS
                5080 REQUEIJAO 1,5 KG 04061090 000 6905 UN 360,000
                """, "11 KG 300.000;5080 UN 360.000");
    }

    @Test
    void extraiDescricaoEmLinhaUnica() {
        List<Map<String, Object>> itens = interpretador.extrairItens("""
                DADOS DO PRODUTO, SERVIÇOS
                11 MANTEIGA 5KG 04051000 000 6905 KG 300,000
                16 NATA 300GR 04022130 000 6905 UN 96,000
                """);

        assertEquals(2, itens.size());
        assertEquals("MANTEIGA 5KG", itens.get(0).get("descricao"));
        assertEquals("NATA 300GR", itens.get(1).get("descricao"));
    }

    @Test
    void extraiDescricaoMultilinhaContinua() {
        List<Map<String, Object>> itens = interpretador.extrairItens("""
                DADOS DO PRODUTO, SERVIÇOS
                12 QUEIJO
                DESCRICAO CONTINUADA
                04061010 000 6905 KG 1.100,000
                """);

        assertEquals(1, itens.size());
        assertEquals("QUEIJO DESCRICAO CONTINUADA", itens.get(0).get("descricao"));
    }

    @Test
    void extraiDescricaoMultilinhaComFragmentosELote() {
        List<Map<String, Object>> itens = interpretador.extrairItens("""
                DADOS DO PRODUTO, SERVIÇOS
                5080 REQUEIJAO
                I
                -
                J
                -
                A
                2 79
                O CREMOSO 1,5 KG
                LOTE:
                04061090 000 6905 UN 360,000
                DADOS ADICIONAIS
                """);

        assertEquals(1, itens.size());
        assertEquals("REQUEIJAO I J A O CREMOSO 1,5 KG", itens.get(0).get("descricao"));
    }

    @Test
    void extraiDescricaoDeCamposReordenadosDesalinhadosSemIncluirLote() {
        List<Map<String, Object>> itens = interpretador.extrairItens("""
                DADOS DO PRODUTO, SERVIÇOS
                5 QKU 04061010 1.222,400 25,000000 30.560,0 3.667,20 12,00
                LGE LIJOOT MUSSARELA ALTO ALEGRE 4 000 6905 KG 0 30.560,00 0,00 0,00
                LOTE: 011126 - 24,250
                2 79
                """);

        assertEquals(1, itens.size());
        assertEquals("QKU LGE LIJOOT MUSSARELA ALTO ALEGRE 4", itens.get(0).get("descricao"));
    }

    // Confere a lista inteira, inclusive ordem e ausência de itens extras/duplicados.
    static void assertItens(InterpretadorRemessaService interpretador, String texto, String esperado) {
        List<Map<String, Object>> itens = interpretador.extrairItens(texto);
        String[] linhas = esperado.isBlank() ? new String[0] : esperado.split(";");
        assertEquals(linhas.length, itens.size(), "Total de itens");
        for (int i = 0; i < linhas.length; i++) {
            String[] campos = linhas[i].split(" ");
            Map<String, Object> item = itens.get(i);
            assertEquals(campos[0], item.get("codigo"), "Código do item " + i);
            assertEquals(campos[1], item.get("unidade"), "Unidade do código " + campos[0]);
            assertEquals(0, new BigDecimal(campos[2]).compareTo((BigDecimal) item.get("quantidade")),
                    "Quantidade do código " + campos[0]);
        }
        assertEquals(itens.stream().map(item -> (String) item.get("codigo")).toList(),
                interpretador.extrairCodigos(texto), "Lista de códigos");
    }
}

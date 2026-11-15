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

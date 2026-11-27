package com.isadiforcci.remessa.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Testes de validação dos DTOs de Salvamento de Remessa")
class SalvarRemessaDTOTest {

    private SalvarItemRemessaDTO criarItemValido() {
        return new SalvarItemRemessaDTO("250", 1L, new BigDecimal("120.500"), "KG");
    }

    private SalvarRemessaDTO criarRemessaValida() {
        return new SalvarRemessaDTO(
                "0058334",
                LocalDate.of(2026, 11, 15),
                "ALTO ALEGRE LATICINIOS",
                "Entrega recebida pela manhã",
                List.of(criarItemValido())
        );
    }

    @Test
    @DisplayName("Deve validar com sucesso remessa completa e itens válidos")
    void deveValidarComSucessoRemessaCompletaValida() {
        SalvarRemessaDTO dto = criarRemessaValida();

        List<String> erros = dto.validar();

        assertTrue(erros.isEmpty(), () -> "Não deveria conter erros, mas retornou: " + erros);
        assertEquals("PENDENTE", dto.getStatus(), "Status deve ser fixado em PENDENTE");
        assertNull(dto.getItens().get(0).getLote(), "Lote deve permanecer nulo");
        assertNull(dto.getItens().get(0).getValidade(), "Validade deve permanecer nula");
    }

    @Test
    @DisplayName("Deve rejeitar número da remessa nulo ou em branco")
    void deveRejeitarNumeroObrigatorioOuVazio() {
        SalvarRemessaDTO dtoNulo = criarRemessaValida();
        dtoNulo.setNumero(null);
        assertTrue(dtoNulo.validar().stream().anyMatch(e -> e.contains("número da remessa é obrigatório")));

        SalvarRemessaDTO dtoVazio = criarRemessaValida();
        dtoVazio.setNumero("   ");
        assertTrue(dtoVazio.validar().stream().anyMatch(e -> e.contains("número da remessa é obrigatório")));
    }

    @Test
    @DisplayName("Deve rejeitar número da remessa com mais de 50 caracteres")
    void deveRejeitarNumeroAcimaDe50Caracteres() {
        SalvarRemessaDTO dto = criarRemessaValida();
        dto.setNumero("N".repeat(51));

        List<String> erros = dto.validar();

        assertTrue(erros.stream().anyMatch(e -> e.contains("máximo 50 caracteres")));
    }

    @Test
    @DisplayName("Deve rejeitar data de recebimento nula")
    void deveRejeitarDataRecebimentoNula() {
        SalvarRemessaDTO dto = criarRemessaValida();
        dto.setDataRecebimento(null);

        List<String> erros = dto.validar();

        assertTrue(erros.stream().anyMatch(e -> e.contains("data de recebimento da remessa é obrigatória")));
    }

    @Test
    @DisplayName("Deve rejeitar origem com mais de 150 caracteres")
    void deveRejeitarOrigemAcimaDe150Caracteres() {
        SalvarRemessaDTO dto = criarRemessaValida();
        dto.setOrigem("F".repeat(151));

        List<String> erros = dto.validar();

        assertTrue(erros.stream().anyMatch(e -> e.contains("máximo 150 caracteres")));
    }

    @Test
    @DisplayName("Deve rejeitar remessa sem itens ou com lista de itens nula")
    void deveRejeitarRemessaSemItensOuComListaNula() {
        SalvarRemessaDTO dtoSemItens = criarRemessaValida();
        dtoSemItens.setItens(Collections.emptyList());
        assertTrue(dtoSemItens.validar().stream().anyMatch(e -> e.contains("pelo menos um item")));

        SalvarRemessaDTO dtoItensNulo = criarRemessaValida();
        dtoItensNulo.setItens(null);
        assertTrue(dtoItensNulo.validar().stream().anyMatch(e -> e.contains("pelo menos um item")));
    }

    @Test
    @DisplayName("Deve rejeitar item com código de fábrica nulo, em branco ou maior que 30 caracteres")
    void deveRejeitarItemComCodigoFabricaInvalido() {
        SalvarRemessaDTO dtoNulo = criarRemessaValida();
        dtoNulo.getItens().get(0).setCodigoFabrica(null);
        assertTrue(dtoNulo.validar().stream().anyMatch(e -> e.contains("código de fábrica é obrigatório")));

        SalvarRemessaDTO dtoVazio = criarRemessaValida();
        dtoVazio.getItens().get(0).setCodigoFabrica("   ");
        assertTrue(dtoVazio.validar().stream().anyMatch(e -> e.contains("código de fábrica é obrigatório")));

        SalvarRemessaDTO dtoLongo = criarRemessaValida();
        dtoLongo.getItens().get(0).setCodigoFabrica("C".repeat(31));
        assertTrue(dtoLongo.validar().stream().anyMatch(e -> e.contains("máximo 30 caracteres")));
    }

    @Test
    @DisplayName("Deve rejeitar item com unidade nula, em branco ou maior que 20 caracteres")
    void deveRejeitarItemComUnidadeInvalida() {
        SalvarRemessaDTO dtoNulo = criarRemessaValida();
        dtoNulo.getItens().get(0).setUnidade(null);
        assertTrue(dtoNulo.validar().stream().anyMatch(e -> e.contains("unidade de medida é obrigatória")));

        SalvarRemessaDTO dtoVazio = criarRemessaValida();
        dtoVazio.getItens().get(0).setUnidade("   ");
        assertTrue(dtoVazio.validar().stream().anyMatch(e -> e.contains("unidade de medida é obrigatória")));

        SalvarRemessaDTO dtoLongo = criarRemessaValida();
        dtoLongo.getItens().get(0).setUnidade("U".repeat(21));
        assertTrue(dtoLongo.validar().stream().anyMatch(e -> e.contains("máximo 20 caracteres")));
    }

    @Test
    @DisplayName("Deve rejeitar item com quantidade nula, negativa ou zero")
    void deveRejeitarItemComQuantidadeNulaOuNaoPositiva() {
        SalvarRemessaDTO dtoNulo = criarRemessaValida();
        dtoNulo.getItens().get(0).setQuantidade(null);
        assertTrue(dtoNulo.validar().stream().anyMatch(e -> e.contains("quantidade é obrigatória")));

        SalvarRemessaDTO dtoZero = criarRemessaValida();
        dtoZero.getItens().get(0).setQuantidade(BigDecimal.ZERO);
        assertTrue(dtoZero.validar().stream().anyMatch(e -> e.contains("estritamente maior que zero")));

        SalvarRemessaDTO dtoNegativo = criarRemessaValida();
        dtoNegativo.getItens().get(0).setQuantidade(new BigDecimal("-1.500"));
        assertTrue(dtoNegativo.validar().stream().anyMatch(e -> e.contains("estritamente maior que zero")));
    }

    @Test
    @DisplayName("Deve rejeitar item com quantidade com mais de 3 casas decimais")
    void deveRejeitarItemComQuantidadeComMaisDe3CasasDecimais() {
        SalvarRemessaDTO dto = criarRemessaValida();
        dto.getItens().get(0).setQuantidade(new BigDecimal("10.1234"));

        List<String> erros = dto.validar();

        assertTrue(erros.stream().anyMatch(e -> e.contains("máximo 3 casas decimais")));
    }

    @Test
    @DisplayName("Deve rejeitar item com quantidade excedendo limite DECIMAL(12,3)")
    void deveRejeitarItemComQuantidadeExcedendoLimiteDecimal12_3() {
        SalvarRemessaDTO dto = criarRemessaValida();
        dto.getItens().get(0).setQuantidade(new BigDecimal("1000000000.000"));

        List<String> erros = dto.validar();

        assertTrue(erros.stream().anyMatch(e -> e.contains("valor máximo permitido para DECIMAL(12,3)")));
    }

    @Test
    @DisplayName("Deve aceitar quantidades válidas com até 3 casas decimais e normalizar unidade para maiúsculas")
    void deveAceitarQuantidadesValidasComAte3CasasDecimais() {
        SalvarItemRemessaDTO item1 = new SalvarItemRemessaDTO("250", 1L, new BigDecimal("10"), "kg");
        SalvarItemRemessaDTO item2 = new SalvarItemRemessaDTO("500", 2L, new BigDecimal("25.5"), "un");
        SalvarItemRemessaDTO item3 = new SalvarItemRemessaDTO("750", 3L, new BigDecimal("999999999.999"), "cx");

        SalvarRemessaDTO dto = new SalvarRemessaDTO(
                "0058334",
                LocalDate.of(2026, 11, 15),
                "Laticinios",
                null,
                List.of(item1, item2, item3)
        );

        List<String> erros = dto.validar();

        assertTrue(erros.isEmpty(), () -> "Erros encontrados: " + erros);
        assertEquals("KG", item1.getUnidade());
        assertEquals("UN", item2.getUnidade());
        assertEquals("CX", item3.getUnidade());
    }
}

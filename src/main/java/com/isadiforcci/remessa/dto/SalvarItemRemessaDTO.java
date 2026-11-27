package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * DTO para transporte e validação dos dados de um item no salvamento de remessa.
 * Compatível com a tabela 'itens_remessa' (DECIMAL(12,3), FK produtos, NOT NULL unidade).
 * 
 * Lote e validade permanecem nulos nesta etapa e não podem ser manipulados pelo cliente.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class SalvarItemRemessaDTO {

    public static final int TAMANHO_MAX_CODIGO_FABRICA = 30;
    public static final int TAMANHO_MAX_UNIDADE = 20;
    public static final int DIGITOS_INTEIROS_QUANTIDADE = 9;
    public static final int CASAS_DECIMAIS_QUANTIDADE = 3;
    public static final BigDecimal QUANTIDADE_MAXIMA_DECIMAL_12_3 = new BigDecimal("999999999.999");

    @NotBlank(message = "O código de fábrica do produto é obrigatório.")
    @Size(max = TAMANHO_MAX_CODIGO_FABRICA, message = "O código de fábrica deve ter no máximo 30 caracteres.")
    private String codigoFabrica;

    private Long produtoId;

    @NotNull(message = "A quantidade do item é obrigatória.")
    @Positive(message = "A quantidade do item deve ser estritamente positiva.")
    @Digits(integer = DIGITOS_INTEIROS_QUANTIDADE, fraction = CASAS_DECIMAIS_QUANTIDADE,
            message = "A quantidade deve respeitar o formato DECIMAL(12,3) com até 3 casas decimais.")
    private BigDecimal quantidade;

    @NotBlank(message = "A unidade de medida é obrigatória.")
    @Size(max = TAMANHO_MAX_UNIDADE, message = "A unidade deve ter no máximo 20 caracteres.")
    private String unidade;

    public SalvarItemRemessaDTO() {
    }

    public SalvarItemRemessaDTO(String codigoFabrica, Long produtoId, BigDecimal quantidade, String unidade) {
        this.codigoFabrica = codigoFabrica != null ? codigoFabrica.trim() : null;
        this.produtoId = produtoId;
        this.quantidade = quantidade;
        this.unidade = unidade != null ? unidade.trim().toUpperCase() : null;
    }

    public String getCodigoFabrica() {
        return codigoFabrica;
    }

    public void setCodigoFabrica(String codigoFabrica) {
        this.codigoFabrica = codigoFabrica != null ? codigoFabrica.trim() : null;
    }

    public Long getProdutoId() {
        return produtoId;
    }

    public void setProdutoId(Long produtoId) {
        this.produtoId = produtoId;
    }

    public BigDecimal getQuantidade() {
        return quantidade;
    }

    public void setQuantidade(BigDecimal quantidade) {
        this.quantidade = quantidade;
    }

    public String getUnidade() {
        return unidade;
    }

    public void setUnidade(String unidade) {
        this.unidade = unidade != null ? unidade.trim().toUpperCase() : null;
    }

    /**
     * Nesta etapa, lote permanece nulo e não é atribuível pelo frontend.
     */
    public String getLote() {
        return null;
    }

    /**
     * Nesta etapa, validade permanece nula e não é atribuível pelo frontend.
     */
    public java.time.LocalDate getValidade() {
        return null;
    }

    /**
     * Validação programática que garante regras de integridade e restrições do banco
     * mesmo na ausência de provedor runtime de Bean Validation.
     *
     * @param indiceItem índice do item para mensagens contextuais (base 1)
     * @return lista de erros encontrados (vazia se o item for válido)
     */
    public List<String> validar(int indiceItem) {
        List<String> erros = new ArrayList<>();
        String prefixo = "Item " + indiceItem + ": ";

        // Código de fábrica
        if (codigoFabrica == null || codigoFabrica.isBlank()) {
            erros.add(prefixo + "o código de fábrica é obrigatório.");
        } else if (codigoFabrica.length() > TAMANHO_MAX_CODIGO_FABRICA) {
            erros.add(prefixo + "o código de fábrica deve ter no máximo " + TAMANHO_MAX_CODIGO_FABRICA + " caracteres.");
        }

        // Unidade
        if (unidade == null || unidade.isBlank()) {
            erros.add(prefixo + "a unidade de medida é obrigatória.");
        } else if (unidade.length() > TAMANHO_MAX_UNIDADE) {
            erros.add(prefixo + "a unidade deve ter no máximo " + TAMANHO_MAX_UNIDADE + " caracteres.");
        }

        // Quantidade
        if (quantidade == null) {
            erros.add(prefixo + "a quantidade é obrigatória.");
        } else if (quantidade.compareTo(BigDecimal.ZERO) <= 0) {
            erros.add(prefixo + "a quantidade deve ser estritamente maior que zero.");
        } else if (quantidade.compareTo(QUANTIDADE_MAXIMA_DECIMAL_12_3) > 0) {
            erros.add(prefixo + "a quantidade excede o valor máximo permitido para DECIMAL(12,3) (máx. 999999999.999).");
        } else {
            BigDecimal normalizada = quantidade.stripTrailingZeros();
            if (normalizada.scale() > CASAS_DECIMAIS_QUANTIDADE) {
                erros.add(prefixo + "a quantidade deve ter no máximo " + CASAS_DECIMAIS_QUANTIDADE + " casas decimais.");
            }
        }

        return erros;
    }

    public List<String> validar() {
        return validar(1);
    }
}

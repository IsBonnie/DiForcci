package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DTO para solicitação de resolução manual e auditável de divergência de unidade
 * de medida em uma ocorrência específica de item da prévia autenticada (Fase 4.9B).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ResolverDivergenciaUnidadeDTO {

    public static final int TAMANHO_MAX_CODIGO_FABRICA = 30;
    public static final int TAMANHO_MIN_JUSTIFICATIVA = 10;
    public static final int TAMANHO_MAX_JUSTIFICATIVA = 500;

    @NotNull(message = "O ID do produto no catálogo é obrigatório.")
    @Positive(message = "O ID do produto no catálogo deve ser positivo.")
    private Long produtoId;

    @NotBlank(message = "O código de fábrica do item é obrigatório.")
    @Size(max = TAMANHO_MAX_CODIGO_FABRICA, message = "O código de fábrica deve ter no máximo 30 caracteres.")
    private String codigoFabrica;

    @NotBlank(message = "A justificativa da resolução é obrigatória.")
    @Size(min = TAMANHO_MIN_JUSTIFICATIVA, max = TAMANHO_MAX_JUSTIFICATIVA,
            message = "A justificativa deve ter entre 10 e 500 caracteres.")
    private String justificativa;

    @NotNull(message = "A confirmação explícita do administrador é obrigatória.")
    private Boolean confirmado;

    public ResolverDivergenciaUnidadeDTO() {
    }

    public ResolverDivergenciaUnidadeDTO(
            Long produtoId,
            String codigoFabrica,
            String justificativa,
            Boolean confirmado) {
        this.produtoId = produtoId;
        this.codigoFabrica = codigoFabrica != null ? codigoFabrica.trim() : null;
        this.justificativa = justificativa != null ? justificativa.trim() : null;
        this.confirmado = confirmado;
    }

    public Long getProdutoId() {
        return produtoId;
    }

    public void setProdutoId(Long produtoId) {
        this.produtoId = produtoId;
    }

    public String getCodigoFabrica() {
        return codigoFabrica;
    }

    public void setCodigoFabrica(String codigoFabrica) {
        this.codigoFabrica = codigoFabrica != null ? codigoFabrica.trim() : null;
    }

    public String getJustificativa() {
        return justificativa;
    }

    public void setJustificativa(String justificativa) {
        this.justificativa = justificativa != null ? justificativa.trim() : null;
    }

    public Boolean getConfirmado() {
        return confirmado;
    }

    public void setConfirmado(Boolean confirmado) {
        this.confirmado = confirmado;
    }

    public List<String> validar() {
        List<String> erros = new ArrayList<>();

        if (produtoId == null || produtoId <= 0) {
            erros.add("O ID do produto cadastrado no catálogo é obrigatório e deve ser positivo.");
        }

        if (codigoFabrica == null || codigoFabrica.isBlank()) {
            erros.add("O código de fábrica do item é obrigatório.");
        } else if (codigoFabrica.trim().length() > TAMANHO_MAX_CODIGO_FABRICA) {
            erros.add("O código de fábrica deve ter no máximo " + TAMANHO_MAX_CODIGO_FABRICA + " caracteres.");
        }

        if (justificativa == null || justificativa.isBlank()) {
            erros.add("A justificativa para resolução da divergência de unidade é obrigatória.");
        } else {
            int len = justificativa.trim().length();
            if (len < TAMANHO_MIN_JUSTIFICATIVA) {
                erros.add("A justificativa deve conter pelo menos " + TAMANHO_MIN_JUSTIFICATIVA + " caracteres úteis.");
            } else if (len > TAMANHO_MAX_JUSTIFICATIVA) {
                erros.add("A justificativa deve ter no máximo " + TAMANHO_MAX_JUSTIFICATIVA + " caracteres.");
            }
        }

        if (confirmado == null || !confirmado) {
            erros.add("A confirmação explícita do administrador é obrigatória para resolver a divergência de unidade.");
        }

        return Collections.unmodifiableList(erros);
    }
}

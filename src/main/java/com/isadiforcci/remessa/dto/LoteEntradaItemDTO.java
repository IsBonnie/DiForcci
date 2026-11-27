package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DTO de entrada representando um lote individual informado na conferência física
 * de um item de remessa (Fase 5).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class LoteEntradaItemDTO {

    public static final int TAMANHO_MAX_NUMERO_LOTE = 50;
    public static final int ESCALA_MAX_QUANTIDADE = 3;

    private String numeroLote;
    private LocalDate dataValidade;
    private BigDecimal quantidade;

    public LoteEntradaItemDTO() {
    }

    public LoteEntradaItemDTO(String numeroLote, LocalDate dataValidade, BigDecimal quantidade) {
        this.numeroLote = numeroLote != null ? numeroLote.trim() : null;
        this.dataValidade = dataValidade;
        this.quantidade = quantidade;
    }

    public List<String> validar(String prefixoContexto) {
        List<String> erros = new ArrayList<>();
        String ctx = (prefixoContexto != null && !prefixoContexto.isBlank()) ? prefixoContexto + ": " : "";

        if (numeroLote == null || numeroLote.trim().isEmpty()) {
            erros.add(ctx + "O número do lote é obrigatório.");
        } else if (numeroLote.trim().length() > TAMANHO_MAX_NUMERO_LOTE) {
            erros.add(ctx + "O número do lote deve ter no máximo " + TAMANHO_MAX_NUMERO_LOTE + " caracteres.");
        }

        if (dataValidade == null) {
            erros.add(ctx + "A data de validade do lote é obrigatória.");
        }

        if (quantidade == null) {
            erros.add(ctx + "A quantidade do lote é obrigatória.");
        } else {
            if (quantidade.compareTo(BigDecimal.ZERO) <= 0) {
                erros.add(ctx + "A quantidade do lote deve ser maior que zero.");
            }
            if (quantidade.stripTrailingZeros().scale() > ESCALA_MAX_QUANTIDADE) {
                erros.add(ctx + "A quantidade do lote não pode possuir mais de " + ESCALA_MAX_QUANTIDADE + " casas decimais.");
            }
        }

        return Collections.unmodifiableList(erros);
    }

    public String getNumeroLote() {
        return numeroLote;
    }

    public void setNumeroLote(String numeroLote) {
        this.numeroLote = numeroLote != null ? numeroLote.trim() : null;
    }

    public LocalDate getDataValidade() {
        return dataValidade;
    }

    public void setDataValidade(LocalDate dataValidade) {
        this.dataValidade = dataValidade;
    }

    public BigDecimal getQuantidade() {
        return quantidade;
    }

    public void setQuantidade(BigDecimal quantidade) {
        this.quantidade = quantidade;
    }
}

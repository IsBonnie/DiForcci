package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * DTO de entrada para confirmação física de lotes e entrada no estoque de uma remessa PENDENTE (Fase 5).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConferirEntradaRemessaDTO {

    private List<ConferirItemRemessaDTO> itens;

    public ConferirEntradaRemessaDTO() {
    }

    public ConferirEntradaRemessaDTO(List<ConferirItemRemessaDTO> itens) {
        this.itens = itens;
    }

    public List<String> validar() {
        List<String> erros = new ArrayList<>();

        if (itens == null || itens.isEmpty()) {
            erros.add("A lista de itens conferidos da remessa é obrigatória.");
            return Collections.unmodifiableList(erros);
        }

        Set<Long> idsItensVistos = new HashSet<>();
        for (int i = 0; i < itens.size(); i++) {
            ConferirItemRemessaDTO item = itens.get(i);
            if (item == null) {
                erros.add("Item #" + (i + 1) + ": Dados do item ausentes.");
                continue;
            }
            erros.addAll(item.validar(i));

            if (item.getItemRemessaId() != null && item.getItemRemessaId() > 0) {
                if (!idsItensVistos.add(item.getItemRemessaId())) {
                    erros.add("O item de remessa ID " + item.getItemRemessaId() + " foi enviado em duplicidade na conferência.");
                }
            }
        }

        return Collections.unmodifiableList(erros);
    }

    public List<ConferirItemRemessaDTO> getItens() {
        return itens;
    }

    public void setItens(List<ConferirItemRemessaDTO> itens) {
        this.itens = itens;
    }
}

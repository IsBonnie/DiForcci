package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * DTO de entrada representando a conferência de lotes de um item específico da remessa (Fase 5).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConferirItemRemessaDTO {

    private Long itemRemessaId;
    private List<LoteEntradaItemDTO> lotes;

    public ConferirItemRemessaDTO() {
    }

    public ConferirItemRemessaDTO(Long itemRemessaId, List<LoteEntradaItemDTO> lotes) {
        this.itemRemessaId = itemRemessaId;
        this.lotes = lotes;
    }

    public List<String> validar(int indiceItem) {
        List<String> erros = new ArrayList<>();
        String ctxItem = "Item #" + (indiceItem + 1);

        if (itemRemessaId == null || itemRemessaId <= 0) {
            erros.add(ctxItem + ": O identificador do item da remessa (itemRemessaId) é obrigatório e deve ser positivo.");
        }

        if (lotes == null || lotes.isEmpty()) {
            erros.add(ctxItem + ": É obrigatório informar pelo menos um lote para cada item da remessa.");
            return Collections.unmodifiableList(erros);
        }

        Set<String> numerosLoteVistos = new HashSet<>();
        for (int i = 0; i < lotes.size(); i++) {
            LoteEntradaItemDTO lote = lotes.get(i);
            String ctxLote = ctxItem + ", Lote #" + (i + 1);
            if (lote == null) {
                erros.add(ctxLote + ": Dados do lote ausentes.");
                continue;
            }
            erros.addAll(lote.validar(ctxLote));

            if (lote.getNumeroLote() != null && !lote.getNumeroLote().trim().isEmpty()) {
                String chaveLote = lote.getNumeroLote().trim().toUpperCase(Locale.ROOT);
                if (!numerosLoteVistos.add(chaveLote)) {
                    erros.add(ctxLote + ": O número de lote '" + lote.getNumeroLote().trim() + "' foi informado em duplicidade para o mesmo item.");
                }
            }
        }

        return Collections.unmodifiableList(erros);
    }

    public Long getItemRemessaId() {
        return itemRemessaId;
    }

    public void setItemRemessaId(Long itemRemessaId) {
        this.itemRemessaId = itemRemessaId;
    }

    public List<LoteEntradaItemDTO> getLotes() {
        return lotes;
    }

    public void setLotes(List<LoteEntradaItemDTO> lotes) {
        this.lotes = lotes;
    }
}

package com.isadiforcci.remessa.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DTO para transporte e validação dos dados de cabeçalho e itens no salvamento de remessa.
 * Compatível com a tabela 'remessas' (numero varchar(50) UNIQUE, data_recebimento date NOT NULL,
 * origem varchar(150), status varchar(30) DEFAULT 'PENDENTE').
 * 
 * O status é sempre fixado em 'PENDENTE' nesta etapa e não pode ser manipulado pelo cliente.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class SalvarRemessaDTO {

    public static final int TAMANHO_MAX_NUMERO = 50;
    public static final int TAMANHO_MAX_ORIGEM = 150;
    public static final String STATUS_PADRAO = "PENDENTE";

    @NotBlank(message = "O identificador da prévia é obrigatório.")
    private String previaId;

    @NotBlank(message = "O número da remessa é obrigatório.")
    @Size(max = TAMANHO_MAX_NUMERO, message = "O número da remessa deve ter no máximo 50 caracteres.")
    private String numero;

    @NotNull(message = "A data de recebimento da remessa é obrigatória.")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate dataRecebimento;

    @Size(max = TAMANHO_MAX_ORIGEM, message = "A origem/fornecedor deve ter no máximo 150 caracteres.")
    private String origem;

    private String observacoes;

    @NotNull(message = "A lista de itens da remessa é obrigatória.")
    @NotEmpty(message = "A remessa deve conter pelo menos um item.")
    @Valid
    private List<SalvarItemRemessaDTO> itens = new ArrayList<>();

    public SalvarRemessaDTO() {
    }

    public SalvarRemessaDTO(String numero, LocalDate dataRecebimento, String origem, String observacoes, List<SalvarItemRemessaDTO> itens) {
        this(null, numero, dataRecebimento, origem, observacoes, itens);
    }

    public SalvarRemessaDTO(String previaId, String numero, LocalDate dataRecebimento, String origem, String observacoes, List<SalvarItemRemessaDTO> itens) {
        this.previaId = previaId != null ? previaId.trim() : null;
        this.numero = numero != null ? numero.trim() : null;
        this.dataRecebimento = dataRecebimento;
        this.origem = origem != null ? origem.trim() : null;
        this.observacoes = observacoes != null ? observacoes.trim() : null;
        if (itens != null) {
            this.itens = new ArrayList<>(itens);
        }
    }

    public String getPreviaId() {
        return previaId;
    }

    public void setPreviaId(String previaId) {
        this.previaId = previaId != null ? previaId.trim() : null;
    }

    public String getNumero() {
        return numero;
    }

    public void setNumero(String numero) {
        this.numero = numero != null ? numero.trim() : null;
    }

    public LocalDate getDataRecebimento() {
        return dataRecebimento;
    }

    public void setDataRecebimento(LocalDate dataRecebimento) {
        this.dataRecebimento = dataRecebimento;
    }

    public String getOrigem() {
        return origem;
    }

    public void setOrigem(String origem) {
        this.origem = origem != null ? origem.trim() : null;
    }

    public String getObservacoes() {
        return observacoes;
    }

    public void setObservacoes(String observacoes) {
        this.observacoes = observacoes != null ? observacoes.trim() : null;
    }

    public List<SalvarItemRemessaDTO> getItens() {
        return itens;
    }

    public void setItens(List<SalvarItemRemessaDTO> itens) {
        this.itens = itens != null ? new ArrayList<>(itens) : new ArrayList<>();
    }

    /**
     * O status da remessa é fixado em 'PENDENTE' na criação e não é configurável pelo frontend.
     */
    public String getStatus() {
        return STATUS_PADRAO;
    }

    /**
     * Validação programática autônoma de cabeçalho e itens.
     * Garante todas as regras de integridade e limites reais das tabelas MySQL.
     *
     * @return lista de mensagens de erro (vazia se a remessa for totalmente válida)
     */
    public List<String> validar() {
        List<String> erros = new ArrayList<>();

        // Número da remessa
        if (numero == null || numero.isBlank()) {
            erros.add("O número da remessa é obrigatório.");
        } else if (numero.length() > TAMANHO_MAX_NUMERO) {
            erros.add("O número da remessa deve ter no máximo " + TAMANHO_MAX_NUMERO + " caracteres.");
        }

        // Data de recebimento
        if (dataRecebimento == null) {
            erros.add("A data de recebimento da remessa é obrigatória.");
        }

        // Origem (opcional, mas com limite de tamanho)
        if (origem != null && origem.length() > TAMANHO_MAX_ORIGEM) {
            erros.add("A origem da remessa deve ter no máximo " + TAMANHO_MAX_ORIGEM + " caracteres.");
        }

        // Itens
        if (itens == null || itens.isEmpty()) {
            erros.add("A remessa deve conter pelo menos um item.");
        } else {
            for (int i = 0; i < itens.size(); i++) {
                SalvarItemRemessaDTO item = itens.get(i);
                if (item == null) {
                    erros.add("Item " + (i + 1) + ": dados do item não informados.");
                } else {
                    erros.addAll(item.validar(i + 1));
                }
            }
        }

        return Collections.unmodifiableList(erros);
    }
}

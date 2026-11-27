package com.isadiforcci.remessa.dto;

import java.math.BigDecimal;

public class PreviaItemRemessaDTO {

    private String previaId;
    private Integer ordem;
    private Integer ocorrenciaCodigo;
    private String codigo;
    private String descricaoPdf;
    private String nomeProduto;
    private Long produtoId;
    private String unidadePdf;
    private String unidadeCadastrada;
    private BigDecimal quantidade;
    private StatusCorrespondencia status;
    private boolean descricaoRequerConferencia;
    private boolean divergenciaResolvida;
    private String unidadeInternaAdotada;
    private String justificativaDivergencia;
    private String divergenciaResolvidaPor;
    private String dataResolucaoDivergencia;

    public PreviaItemRemessaDTO() {
    }

    public PreviaItemRemessaDTO(
            String codigo,
            String nomeProduto,
            Long produtoId,
            String unidadePdf,
            String unidadeCadastrada,
            BigDecimal quantidade,
            StatusCorrespondencia status) {
        this(codigo, null, nomeProduto, produtoId, unidadePdf, unidadeCadastrada, quantidade, status, false);
    }

    public PreviaItemRemessaDTO(
            String codigo,
            String descricaoPdf,
            String nomeProduto,
            Long produtoId,
            String unidadePdf,
            String unidadeCadastrada,
            BigDecimal quantidade,
            StatusCorrespondencia status) {
        this(codigo, descricaoPdf, nomeProduto, produtoId, unidadePdf, unidadeCadastrada, quantidade, status, false);
    }

    public PreviaItemRemessaDTO(
            String codigo,
            String descricaoPdf,
            String nomeProduto,
            Long produtoId,
            String unidadePdf,
            String unidadeCadastrada,
            BigDecimal quantidade,
            StatusCorrespondencia status,
            boolean descricaoRequerConferencia) {
        this(null, null, codigo, descricaoPdf, nomeProduto, produtoId, unidadePdf, unidadeCadastrada, quantidade, status, descricaoRequerConferencia);
    }

    public PreviaItemRemessaDTO(
            Integer ordem,
            Integer ocorrenciaCodigo,
            String codigo,
            String descricaoPdf,
            String nomeProduto,
            Long produtoId,
            String unidadePdf,
            String unidadeCadastrada,
            BigDecimal quantidade,
            StatusCorrespondencia status,
            boolean descricaoRequerConferencia) {
        this.ordem = ordem;
        this.ocorrenciaCodigo = ocorrenciaCodigo;
        this.codigo = codigo;
        this.descricaoPdf = descricaoPdf;
        this.nomeProduto = nomeProduto;
        this.produtoId = produtoId;
        this.unidadePdf = unidadePdf;
        this.unidadeCadastrada = unidadeCadastrada;
        this.quantidade = quantidade;
        this.status = status;
        this.descricaoRequerConferencia = descricaoRequerConferencia;
    }

    public String getPreviaId() {
        return previaId;
    }

    public void setPreviaId(String previaId) {
        this.previaId = previaId;
    }

    public Integer getOrdem() {
        return ordem;
    }

    public void setOrdem(Integer ordem) {
        this.ordem = ordem;
    }

    public Integer getOcorrenciaCodigo() {
        return ocorrenciaCodigo;
    }

    public void setOcorrenciaCodigo(Integer ocorrenciaCodigo) {
        this.ocorrenciaCodigo = ocorrenciaCodigo;
    }

    public String getCodigo() {
        return codigo;
    }

    public void setCodigo(String codigo) {
        this.codigo = codigo;
    }

    public String getDescricaoPdf() {
        return descricaoPdf;
    }

    public void setDescricaoPdf(String descricaoPdf) {
        this.descricaoPdf = descricaoPdf;
    }

    public String getNomeProduto() {
        return nomeProduto;
    }

    public void setNomeProduto(String nomeProduto) {
        this.nomeProduto = nomeProduto;
    }

    public Long getProdutoId() {
        return produtoId;
    }

    public void setProdutoId(Long produtoId) {
        this.produtoId = produtoId;
    }

    public String getUnidadePdf() {
        return unidadePdf;
    }

    public void setUnidadePdf(String unidadePdf) {
        this.unidadePdf = unidadePdf;
    }

    public String getUnidadeCadastrada() {
        return unidadeCadastrada;
    }

    public void setUnidadeCadastrada(String unidadeCadastrada) {
        this.unidadeCadastrada = unidadeCadastrada;
    }

    public BigDecimal getQuantidade() {
        return quantidade;
    }

    public void setQuantidade(BigDecimal quantidade) {
        this.quantidade = quantidade;
    }

    public StatusCorrespondencia getStatus() {
        return status;
    }

    public void setStatus(StatusCorrespondencia status) {
        this.status = status;
    }

    public boolean isDescricaoRequerConferencia() {
        return descricaoRequerConferencia;
    }

    public void setDescricaoRequerConferencia(boolean descricaoRequerConferencia) {
        this.descricaoRequerConferencia = descricaoRequerConferencia;
    }

    public boolean isDivergenciaResolvida() {
        return divergenciaResolvida;
    }

    public void setDivergenciaResolvida(boolean divergenciaResolvida) {
        this.divergenciaResolvida = divergenciaResolvida;
    }

    public String getUnidadeInternaAdotada() {
        return unidadeInternaAdotada;
    }

    public void setUnidadeInternaAdotada(String unidadeInternaAdotada) {
        this.unidadeInternaAdotada = unidadeInternaAdotada;
    }

    public String getJustificativaDivergencia() {
        return justificativaDivergencia;
    }

    public void setJustificativaDivergencia(String justificativaDivergencia) {
        this.justificativaDivergencia = justificativaDivergencia;
    }

    public String getDivergenciaResolvidaPor() {
        return divergenciaResolvidaPor;
    }

    public void setDivergenciaResolvidaPor(String divergenciaResolvidaPor) {
        this.divergenciaResolvidaPor = divergenciaResolvidaPor;
    }

    public String getDataResolucaoDivergencia() {
        return dataResolucaoDivergencia;
    }

    public void setDataResolucaoDivergencia(String dataResolucaoDivergencia) {
        this.dataResolucaoDivergencia = dataResolucaoDivergencia;
    }
}

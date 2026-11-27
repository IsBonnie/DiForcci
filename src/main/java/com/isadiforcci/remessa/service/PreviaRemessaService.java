package com.isadiforcci.remessa.service;

import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;
import com.isadiforcci.remessa.dto.PreviaItemRemessaDTO;
import com.isadiforcci.remessa.dto.StatusCorrespondencia;
import com.isadiforcci.remessa.service.ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class PreviaRemessaService {

    private final PdfRemessaService pdfRemessaService;
    private final InterpretadorRemessaService interpretadorRemessaService;
    private final ProdutoRepository produtoRepository;
    private final ExtratorDescricaoCoordenadasService extratorDescricaoCoordenadasService;
    private final GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService;

    public PreviaRemessaService(
            PdfRemessaService pdfRemessaService,
            InterpretadorRemessaService interpretadorRemessaService,
            ProdutoRepository produtoRepository) {
        this(
                pdfRemessaService,
                interpretadorRemessaService,
                produtoRepository,
                new ExtratorDescricaoCoordenadasService(),
                new GerenciadorPreviaAutenticadaService()
        );
    }

    public PreviaRemessaService(
            PdfRemessaService pdfRemessaService,
            InterpretadorRemessaService interpretadorRemessaService,
            ProdutoRepository produtoRepository,
            ExtratorDescricaoCoordenadasService extratorDescricaoCoordenadasService) {
        this(
                pdfRemessaService,
                interpretadorRemessaService,
                produtoRepository,
                extratorDescricaoCoordenadasService,
                new GerenciadorPreviaAutenticadaService()
        );
    }

    @Autowired
    public PreviaRemessaService(
            PdfRemessaService pdfRemessaService,
            InterpretadorRemessaService interpretadorRemessaService,
            ProdutoRepository produtoRepository,
            ExtratorDescricaoCoordenadasService extratorDescricaoCoordenadasService,
            GerenciadorPreviaAutenticadaService gerenciadorPreviaAutenticadaService) {
        this.pdfRemessaService = pdfRemessaService;
        this.interpretadorRemessaService = interpretadorRemessaService;
        this.produtoRepository = produtoRepository;
        this.extratorDescricaoCoordenadasService = extratorDescricaoCoordenadasService;
        this.gerenciadorPreviaAutenticadaService = gerenciadorPreviaAutenticadaService;
    }

    public List<PreviaItemRemessaDTO> gerarPrevia(MultipartFile arquivo) throws IOException {
        return gerarPrevia(arquivo, null);
    }

    public List<PreviaItemRemessaDTO> gerarPrevia(MultipartFile arquivo, String sessionId) throws IOException {
        String texto = pdfRemessaService.extrairTexto(arquivo);
        List<Map<String, Object>> itens = interpretadorRemessaService.extrairItens(texto);
        List<ItemDescricaoCoordenada> itensCoordenadas = itens.isEmpty()
                ? Collections.emptyList()
                : extratorDescricaoCoordenadasService.extrairItensSeguramente(arquivo);
        return conciliarERegistrarPrevia(itens, itensCoordenadas, sessionId);
    }

    public List<PreviaItemRemessaDTO> conciliarERegistrarPrevia(
            List<Map<String, Object>> itensExtraidos,
            List<ItemDescricaoCoordenada> itensCoordenadas,
            String sessionId) {
        List<PreviaItemRemessaDTO> previa = conciliarItens(itensExtraidos, itensCoordenadas);
        if (!previa.isEmpty() && sessionId != null && !sessionId.isBlank()) {
            String previaId = gerenciadorPreviaAutenticadaService.registrarPrevia(sessionId, itensExtraidos);
            for (PreviaItemRemessaDTO item : previa) {
                item.setPreviaId(previaId);
            }
        }
        return previa;
    }

    public List<PreviaItemRemessaDTO> conciliarItens(List<Map<String, Object>> itensExtraidos) {
        return conciliarItens(itensExtraidos, Collections.emptyList());
    }

    public List<PreviaItemRemessaDTO> conciliarItens(
            List<Map<String, Object>> itensExtraidos,
            List<ItemDescricaoCoordenada> itensCoordenadas) {
        List<PreviaItemRemessaDTO> previa = new ArrayList<>();

        if (itensExtraidos == null || itensExtraidos.isEmpty()) {
            return previa;
        }

        // Contabiliza ocorrências de cada código na lista fiscal para associar com segurança códigos repetidos
        Map<String, Integer> contagemFiscalPorCodigo = new HashMap<>();
        for (Map<String, Object> item : itensExtraidos) {
            String cod = (String) item.get("codigo");
            if (cod != null) {
                contagemFiscalPorCodigo.merge(cod.trim(), 1, Integer::sum);
            }
        }

        // Agrupa as descrições extraídas por coordenadas por código, preservando a ordem de ocorrência na nota
        Map<String, List<String>> descricoesCoordenadasPorCodigo = new HashMap<>();
        if (itensCoordenadas != null) {
            for (ItemDescricaoCoordenada itemCoord : itensCoordenadas) {
                if (itemCoord != null && itemCoord.codigo() != null) {
                    descricoesCoordenadasPorCodigo
                            .computeIfAbsent(itemCoord.codigo().trim(), k -> new ArrayList<>())
                            .add(itemCoord.descricao());
                }
            }
        }

        Map<String, Integer> ocorrenciaAtualPorCodigo = new HashMap<>();

        for (int i = 0; i < itensExtraidos.size(); i++) {
            Map<String, Object> item = itensExtraidos.get(i);
            int ordemItem = i + 1;
            String codigo = (String) item.get("codigo");
            String codigoNormalizado = codigo != null ? codigo.trim() : "";
            int indiceOcorrencia = ocorrenciaAtualPorCodigo.getOrDefault(codigoNormalizado, 0);
            int numeroOcorrencia = indiceOcorrencia + 1;
            ocorrenciaAtualPorCodigo.put(codigoNormalizado, numeroOcorrencia);

            String descricaoBruta = (String) item.get("descricao");
            String descricaoFallback = (descricaoBruta != null && !descricaoBruta.isBlank())
                    ? descricaoBruta.trim()
                    : null;

            String descricaoPdf = descricaoFallback;
            boolean requerConferencia = true;

            List<String> descricoesCoord = descricoesCoordenadasPorCodigo.get(codigoNormalizado);
            int totalEsperadoDoCodigo = contagemFiscalPorCodigo.getOrDefault(codigoNormalizado, 0);

            if (descricoesCoord != null
                    && descricoesCoord.size() == totalEsperadoDoCodigo
                    && indiceOcorrencia < descricoesCoord.size()) {
                String candidata = descricoesCoord.get(indiceOcorrencia);
                if (candidata != null && !candidata.isBlank()) {
                    descricaoPdf = candidata.trim();
                    requerConferencia = false;
                }
            }

            String unidadePdf = (String) item.get("unidade");
            BigDecimal quantidade = (BigDecimal) item.get("quantidade");

            Optional<Produto> produtoOpt = produtoRepository.findByCodigoFabrica(codigo);

            if (produtoOpt.isEmpty()) {
                previa.add(new PreviaItemRemessaDTO(
                        ordemItem,
                        numeroOcorrencia,
                        codigo,
                        descricaoPdf,
                        null,
                        null,
                        unidadePdf,
                        null,
                        quantidade,
                        StatusCorrespondencia.NAO_CADASTRADO,
                        requerConferencia
                ));
            } else {
                Produto produto = produtoOpt.get();
                String unidadeCadastrada = produto.getUnidade();

                boolean unidadeCompativel = unidadePdf != null
                        && unidadeCadastrada != null
                        && unidadePdf.trim().equalsIgnoreCase(unidadeCadastrada.trim());

                StatusCorrespondencia status = unidadeCompativel
                        ? StatusCorrespondencia.CORRESPONDENTE
                        : StatusCorrespondencia.DIVERGENCIA_UNIDADE;

                previa.add(new PreviaItemRemessaDTO(
                        ordemItem,
                        numeroOcorrencia,
                        codigo,
                        descricaoPdf,
                        produto.getNome(),
                        produto.getId(),
                        unidadePdf,
                        unidadeCadastrada,
                        quantidade,
                        status,
                        requerConferencia
                ));
            }
        }

        return previa;
    }
}

package com.isadiforcci.remessa.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ExtratorDescricaoCoordenadasService {

    // Tolerância vertical (em pt) para agrupar glifos da mesma sublinha sem fundir a sublinha seguinte (+6.0 pt)
    private static final float TOLERANCIA_Y_SUBLINHA = 1.5f;
    // Tolerância vertical entre o NCM e o código do produto na mesma linha de item (~0.75 pt de diferença)
    private static final float TOLERANCIA_Y_ANCORA_ITEM = 2.0f;

    private static final Pattern LOTE_INICIO = Pattern.compile("(?i)\\bLOTE\\s*:");

    public record ItemDescricaoCoordenada(
            String codigo,
            String ncm,
            String descricao,
            int pagina,
            float yBase
    ) {}

    public List<ItemDescricaoCoordenada> extrairItensSeguramente(MultipartFile arquivo) {
        if (arquivo == null || arquivo.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            return extrairItensPorCoordenadas(arquivo.getBytes());
        } catch (Exception erro) {
            return Collections.emptyList();
        }
    }

    public List<ItemDescricaoCoordenada> extrairItensPorCoordenadas(MultipartFile arquivo) throws IOException {
        if (arquivo == null || arquivo.isEmpty()) {
            return Collections.emptyList();
        }
        return extrairItensPorCoordenadas(arquivo.getBytes());
    }

    public List<ItemDescricaoCoordenada> extrairItensPorCoordenadas(byte[] pdfBytes) throws IOException {
        if (pdfBytes == null || pdfBytes.length == 0) {
            return Collections.emptyList();
        }

        List<ItemDescricaoCoordenada> resultado = new ArrayList<>();

        try (PDDocument documento = Loader.loadPDF(pdfBytes)) {
            int totalPaginas = documento.getNumberOfPages();

            for (int pagina = 1; pagina <= totalPaginas; pagina++) {
                List<Glifo> glifosPagina = coletarGlifosDaPagina(documento, pagina);
                boolean paginaValida = extrairItensDaPagina(glifosPagina, pagina, resultado);
                if (!paginaValida) {
                    // Se uma página contiver seção de produtos mas o cabeçalho/layout não puder ser
                    // identificado com segurança, invalida a extração por coordenadas para acionar o fallback.
                    return Collections.emptyList();
                }
            }
        }

        return resultado;
    }

    private List<Glifo> coletarGlifosDaPagina(PDDocument documento, int pagina) throws IOException {
        List<Glifo> glifos = new ArrayList<>();
        PDFTextStripper coletor = new PDFTextStripper() {
            @Override
            protected void processTextPosition(TextPosition tp) {
                String u = tp.getUnicode();
                if (u == null || u.isEmpty()) {
                    return;
                }
                glifos.add(new Glifo(
                        u,
                        tp.getXDirAdj(),
                        tp.getXDirAdj() + tp.getWidthDirAdj(),
                        tp.getYDirAdj()
                ));
            }
        };
        coletor.setSortByPosition(false);
        coletor.setStartPage(pagina);
        coletor.setEndPage(pagina);
        coletor.getText(documento);
        return glifos;
    }

    private boolean extrairItensDaPagina(
            List<Glifo> glifosPagina,
            int pagina,
            List<ItemDescricaoCoordenada> acumulador) {

        List<Sublinha> linhasGerais = agruparEmSublinhas(glifosPagina, TOLERANCIA_Y_SUBLINHA);

        float ySecaoProdutos = -1.0f;
        float yFimSecao = Float.MAX_VALUE;
        LimitesColunas limitesColunas = null;
        float yCabecalhoColunas = -1.0f;

        for (Sublinha sl : linhasGerais) {
            String textoLinha = sl.reconstruirTexto().toUpperCase();
            if (ySecaoProdutos < 0 && textoLinha.contains("DADOS DO PRODUTO")) {
                ySecaoProdutos = sl.yMedia;
                continue;
            }
            if (ySecaoProdutos >= 0) {
                if (limitesColunas == null && textoLinha.contains("COD") && textoLinha.contains("DESCRI") && textoLinha.contains("NCM")) {
                    limitesColunas = detectarLimitesPeloCabecalho(sl);
                    yCabecalhoColunas = sl.yMedia;
                } else if (textoLinha.contains("CÁLCULO DO ISSQN")
                        || textoLinha.contains("CALCULO DO ISSQN")
                        || textoLinha.contains("DADOS ADICIONAIS")) {
                    yFimSecao = sl.yMedia - TOLERANCIA_Y_SUBLINHA;
                    break;
                }
            }
        }

        // Página sem seção de produtos: nada a extrair, mas não é erro de layout.
        if (ySecaoProdutos < 0) {
            return true;
        }

        // Se a seção "DADOS DO PRODUTO" existe, mas o cabeçalho das colunas não pôde ser
        // identificado com segurança geométrica, aborta para usar o fallback textual.
        if (limitesColunas == null || yCabecalhoColunas < 0) {
            return false;
        }

        final float yMinTabela = yCabecalhoColunas + 2.0f;
        final float yMaxTabela = yFimSecao;

        List<Glifo> glifosCodigo = new ArrayList<>();
        List<Glifo> glifosDescricao = new ArrayList<>();
        List<Glifo> glifosNcm = new ArrayList<>();

        for (Glifo g : glifosPagina) {
            if (g.y <= yMinTabela || g.y >= yMaxTabela) {
                continue;
            }
            if (g.x >= limitesColunas.xCodigoMin && g.x < limitesColunas.xCodigoMax) {
                glifosCodigo.add(g);
            } else if (g.x >= limitesColunas.xDescricaoMin && g.x < limitesColunas.xDescricaoMax) {
                glifosDescricao.add(g);
            } else if (g.x >= limitesColunas.xNcmMin && g.x < limitesColunas.xNcmMax) {
                glifosNcm.add(g);
            }
        }

        List<Sublinha> sublinhasCodigo = agruparEmSublinhas(glifosCodigo, TOLERANCIA_Y_SUBLINHA);
        List<Sublinha> sublinhasNcm = agruparEmSublinhas(glifosNcm, TOLERANCIA_Y_SUBLINHA);
        List<Sublinha> sublinhasDescricao = agruparEmSublinhas(glifosDescricao, TOLERANCIA_Y_SUBLINHA);

        List<AncoraItem> ancoras = new ArrayList<>();
        for (Sublinha slNcm : sublinhasNcm) {
            String ncmTexto = slNcm.reconstruirTexto().replaceAll("\\s+", "");
            if (!ncmTexto.matches("^\\d{8}$")) {
                continue;
            }

            Sublinha codigoAlinhado = null;
            for (Sublinha slCod : sublinhasCodigo) {
                String codTexto = slCod.reconstruirTexto().replaceAll("\\s+", "");
                if (codTexto.matches("^\\d{1,6}$")
                        && Math.abs(slCod.yMedia - slNcm.yMedia) <= TOLERANCIA_Y_ANCORA_ITEM) {
                    codigoAlinhado = slCod;
                    break;
                }
            }

            if (codigoAlinhado != null) {
                ancoras.add(new AncoraItem(
                        codigoAlinhado.reconstruirTexto().replaceAll("\\s+", ""),
                        ncmTexto,
                        slNcm.yMedia
                ));
            }
        }

        for (int i = 0; i < ancoras.size(); i++) {
            AncoraItem atual = ancoras.get(i);
            float yTopoItem = atual.yBase - TOLERANCIA_Y_SUBLINHA;
            float yBaseProximoItem = (i + 1 < ancoras.size())
                    ? (ancoras.get(i + 1).yBase - TOLERANCIA_Y_SUBLINHA)
                    : yMaxTabela;

            List<String> partesDescricao = new ArrayList<>();
            for (Sublinha slDesc : sublinhasDescricao) {
                if (slDesc.yMedia < yTopoItem || slDesc.yMedia >= yBaseProximoItem) {
                    continue;
                }

                String textoSublinha = slDesc.reconstruirTexto();
                if (textoSublinha.isEmpty()) {
                    continue;
                }

                Matcher loteMatcher = LOTE_INICIO.matcher(textoSublinha);
                if (loteMatcher.find()) {
                    String antesDoLote = textoSublinha.substring(0, loteMatcher.start()).trim();
                    if (!antesDoLote.isEmpty()) {
                        partesDescricao.add(antesDoLote);
                    }
                    break;
                } else {
                    partesDescricao.add(textoSublinha);
                }
            }

            String descricaoLimpa = String.join(" ", partesDescricao).replaceAll("\\s+", " ").trim();
            acumulador.add(new ItemDescricaoCoordenada(
                    atual.codigo,
                    atual.ncm,
                    descricaoLimpa,
                    pagina,
                    atual.yBase
            ));
        }

        return true;
    }

    /**
     * Identifica os limites horizontais das colunas dinamicamente a partir das coordenadas X
     * reais dos títulos "COD", "DESCRI", "NCM" e "CST" no cabeçalho da tabela.
     */
    private LimitesColunas detectarLimitesPeloCabecalho(Sublinha linhaCabecalho) {
        linhaCabecalho.glifos.sort(Comparator.comparingDouble(g -> g.x));

        StringBuilder textoColado = new StringBuilder();
        List<Float> xPorIndice = new ArrayList<>();

        for (Glifo g : linhaCabecalho.glifos) {
            String u = g.unicode.toUpperCase();
            for (int c = 0; c < u.length(); c++) {
                textoColado.append(u.charAt(c));
                xPorIndice.add(g.x);
            }
        }

        String cabecalho = textoColado.toString();
        int idxCod = cabecalho.indexOf("COD");
        if (idxCod < 0) {
            return null;
        }
        int idxDesc = cabecalho.indexOf("DESCRI", idxCod + 3);
        if (idxDesc < 0) {
            return null;
        }
        int idxNcm = cabecalho.indexOf("NCM", idxDesc + 6);
        if (idxNcm < 0) {
            return null;
        }
        int idxCst = cabecalho.indexOf("CST", idxNcm + 3);

        float xCod = xPorIndice.get(idxCod);
        float xDesc = xPorIndice.get(idxDesc);
        float xNcm = xPorIndice.get(idxNcm);
        float xCst = idxCst >= 0 ? xPorIndice.get(idxCst) : (xNcm + 32.0f);

        // Validação de consistência geométrica das colunas detectadas
        if ((xDesc - xCod) < 15.0f || (xNcm - xDesc) < 50.0f || (xCst - xNcm) < 18.0f) {
            return null;
        }

        return new LimitesColunas(
                Math.max(0.0f, xCod - 5.0f),
                xDesc - 2.0f,
                xDesc - 2.0f,
                xNcm - 1.0f,
                xNcm - 2.0f,
                xCst - 1.0f
        );
    }

    private List<Sublinha> agruparEmSublinhas(List<Glifo> glifos, float toleranciaY) {
        List<Sublinha> sublinhas = new ArrayList<>();
        for (Glifo g : glifos) {
            if (g.unicode.isEmpty()) {
                continue;
            }
            Sublinha encontrada = null;
            for (Sublinha sl : sublinhas) {
                if (Math.abs(g.y - sl.yMedia) <= toleranciaY) {
                    encontrada = sl;
                    break;
                }
            }
            if (encontrada != null) {
                encontrada.adicionar(g);
            } else {
                sublinhas.add(new Sublinha(g));
            }
        }
        sublinhas.sort(Comparator.comparingDouble(sl -> sl.yMedia));
        return sublinhas;
    }

    private record LimitesColunas(
            float xCodigoMin,
            float xCodigoMax,
            float xDescricaoMin,
            float xDescricaoMax,
            float xNcmMin,
            float xNcmMax
    ) {}

    private record AncoraItem(String codigo, String ncm, float yBase) {}

    private static class Glifo {
        final String unicode;
        final float x;
        final float fimX;
        final float y;

        Glifo(String unicode, float x, float fimX, float y) {
            this.unicode = unicode;
            this.x = x;
            this.fimX = fimX;
            this.y = y;
        }
    }

    private static class Sublinha {
        float yMedia;
        final List<Glifo> glifos = new ArrayList<>();

        Sublinha(Glifo primeiro) {
            this.yMedia = primeiro.y;
            this.glifos.add(primeiro);
        }

        void adicionar(Glifo g) {
            int n = glifos.size();
            this.yMedia = (this.yMedia * n + g.y) / (n + 1);
            this.glifos.add(g);
        }

        String reconstruirTexto() {
            glifos.sort(Comparator.comparingDouble(g -> g.x));
            StringBuilder sb = new StringBuilder();
            Glifo anterior = null;
            for (Glifo g : glifos) {
                if (anterior != null) {
                    float gap = g.x - anterior.fimX;
                    if (gap > 1.5f
                            && sb.length() > 0
                            && sb.charAt(sb.length() - 1) != ' '
                            && !g.unicode.startsWith(" ")) {
                        sb.append(' ');
                    }
                }
                sb.append(g.unicode);
                anterior = g;
            }
            return sb.toString().replaceAll("\\s+", " ").trim();
        }
    }
}

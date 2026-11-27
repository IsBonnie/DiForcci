
package com.isadiforcci.remessa.service;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class InterpretadorRemessaService {

    // Campos fiscais de cada produto:
    // NCM, CST, CFOP, unidade e quantidade.
    private static final Pattern CAMPOS_FISCAIS = Pattern.compile(
        "\\b\\d{8}\\s+\\d{3}\\s+\\d{4}\\s+" +
        "(KG|UN)\\s+(\\d[\\d.]*,\\d{3})\\b"
    );

    // Código do produto no início da linha.
    private static final Pattern CODIGO_INICIO = Pattern.compile(
        "^\\s*(\\d{1,6})\\s+\\S+"
    );

    // Formato observado na NF 0058334: NCM, quantidade e preço unitário
    // na linha inicial; CST, CFOP e unidade na continuação da descrição.
    // Exige o preço com seis casas para não escolher um número solto de lote.
    private static final Pattern NCM_QUANTIDADE_REORDENADOS = Pattern.compile(
        "\\b\\d{8}\\s+(\\d[\\d.]*,\\d{3})\\s+\\d[\\d.]*,\\d{6}(?![\\d.,])"
    );
    private static final Pattern TRIBUTACAO_UNIDADE = Pattern.compile(
        "\\b\\d{3}\\s+\\d{4}\\s+(KG|UN)\\b"
    );
    private static final Pattern CODIGO_PREFIXO = Pattern.compile("^\\s*\\d{1,6}\\s+");
    private static final Pattern LOTE_TRECHO = Pattern.compile("(?i)\\bLOTE\\s*:.*");

    public List<String> extrairCodigos(String texto) {

        List<String> codigos = new ArrayList<>();

        for (Map<String, Object> item : extrairItens(texto)) {
            codigos.add((String) item.get("codigo"));
        }

        return codigos;
    }

    public List<Map<String, Object>> extrairItens(String texto) {

        List<Map<String, Object>> itens = new ArrayList<>();
        String[] linhas = texto.split("\\R");

        boolean dentroProdutos = false;

        for (int i = 0; i < linhas.length; i++) {

            String linha = linhas[i].trim();

            if (linha.contains("DADOS DO PRODUTO, SERVIÇOS")) {
                dentroProdutos = true;
                continue;
            }

            if (linha.contains("CÁLCULO DO ISSQN")
                    || linha.contains("DADOS ADICIONAIS")) {
                dentroProdutos = false;
                continue;
            }

            if (!dentroProdutos) {
                continue;
            }

            Matcher codigoMatcher = CODIGO_INICIO.matcher(linha);

            if (!codigoMatcher.find()) {
                continue;
            }

            String codigo = codigoMatcher.group(1);

            // Evita números isolados, como quantidades de lotes.
            if (!linha.matches("^\\d{1,6}\\s+.*[A-Za-z].*")) {
                continue;
            }

            // Procura somente dentro do produto atual, mesmo quando o PDFBox
            // fragmenta a descrição em várias linhas.
            Matcher camposMatcher = null;
            int fimProduto = i;

            for (int indice = i; indice < linhas.length; indice++) {

                String linhaBusca = linhas[indice].trim();

                if (linhaBusca.contains("CÁLCULO DO ISSQN")
                        || linhaBusca.contains("DADOS ADICIONAIS")
                        || linhaBusca.contains("DADOS DO PRODUTO, SERVIÇOS")) {
                    break;
                }

                // Usa os mesmos critérios do início de item. Fragmentos apenas
                // numéricos, como "2 79", não encerram a busca.
                if (indice > i
                        && CODIGO_INICIO.matcher(linhaBusca).find()
                        && linhaBusca.matches("^\\d{1,6}\\s+.*[A-Za-z].*")) {
                    break;
                }

                fimProduto = indice + 1;
                Matcher candidato = CAMPOS_FISCAIS.matcher(linhaBusca);

                if (candidato.find()) {
                    camposMatcher = candidato;
                    break;
                }
            }

            String unidade;
            String quantidadeOriginal;
            if (camposMatcher != null) {
                unidade = camposMatcher.group(1);
                quantidadeOriginal = camposMatcher.group(2);
            } else {
                String[] campos = extrairCamposReordenados(linhas, i, fimProduto);
                if (campos == null) {
                    continue;
                }
                unidade = campos[0];
                quantidadeOriginal = campos[1];
            }

            String quantidadeTexto = quantidadeOriginal
                .replace(".", "")
                .replace(",", ".");

            BigDecimal quantidade = new BigDecimal(quantidadeTexto);
            String descricao = extrairDescricao(linhas, i, fimProduto);

            itens.add(Map.of(
                "codigo", codigo,
                "descricao", descricao,
                "unidade", unidade,
                "quantidade", quantidade
            ));
        }

        return itens;
    }

    private String extrairDescricao(String[] linhas, int inicio, int fim) {
        List<String> partes = new ArrayList<>();

        for (int indice = inicio; indice < fim; indice++) {
            String trecho = linhas[indice].trim();
            if (indice == inicio) {
                trecho = CODIGO_PREFIXO.matcher(trecho).replaceFirst("").trim();
            }

            boolean encerrouCamposFiscais = false;

            Matcher camposMatcher = CAMPOS_FISCAIS.matcher(trecho);
            if (camposMatcher.find()) {
                trecho = trecho.substring(0, camposMatcher.start()).trim();
                encerrouCamposFiscais = true;
            } else {
                Matcher reordenadoMatcher = NCM_QUANTIDADE_REORDENADOS.matcher(trecho);
                if (reordenadoMatcher.find()) {
                    trecho = trecho.substring(0, reordenadoMatcher.start()).trim();
                }

                if (indice > inicio) {
                    Matcher tributacaoMatcher = TRIBUTACAO_UNIDADE.matcher(trecho);
                    if (tributacaoMatcher.find()) {
                        trecho = trecho.substring(0, tributacaoMatcher.start()).trim();
                        encerrouCamposFiscais = true;
                    }
                }
            }

            trecho = LOTE_TRECHO.matcher(trecho).replaceFirst("").trim();

            if (!trecho.isEmpty() && trecho.matches(".*[A-Za-zÀ-ÿ].*")) {
                partes.add(trecho);
            }

            if (encerrouCamposFiscais) {
                break;
            }
        }

        return String.join(" ", partes).replaceAll("\\s+", " ").trim();
    }

    private String[] extrairCamposReordenados(String[] linhas, int inicio, int fim) {
        // A quantidade precisa estar ligada ao NCM na própria linha do código.
        Matcher quantidade = NCM_QUANTIDADE_REORDENADOS.matcher(linhas[inicio]);
        if (!quantidade.find()) {
            return null;
        }
        String valor = quantidade.group(1);
        if (quantidade.find()) {
            return null;
        }

        // Mais de uma sequência fiscal é ambígua, mesmo com unidades iguais.
        String unidade = null;
        for (int indice = inicio; indice < fim; indice++) {
            if (indice > inicio
                    && NCM_QUANTIDADE_REORDENADOS.matcher(linhas[indice]).find()) {
                return null;
            }
            Matcher fiscal = TRIBUTACAO_UNIDADE.matcher(linhas[indice]);
            while (fiscal.find()) {
                if (indice == inicio || unidade != null) {
                    return null;
                }
                unidade = fiscal.group(1);
            }
        }
        return unidade == null ? null : new String[] {unidade, valor};
    }
}

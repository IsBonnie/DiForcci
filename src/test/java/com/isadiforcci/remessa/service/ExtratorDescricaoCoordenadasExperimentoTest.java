package com.isadiforcci.remessa.service;

import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;
import com.isadiforcci.remessa.dto.PreviaItemRemessaDTO;
import com.isadiforcci.remessa.service.ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.query.FluentQuery;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class ExtratorDescricaoCoordenadasExperimentoTest {

    private static final List<String> NOTAS_REAIS = List.of("0058334", "56771", "57222", "57690");

    private static final Map<String, String> DESCRICOES_ESPERADAS_POR_CODIGO = Map.ofEntries(
            Map.entry("5", "QUEIJO MUSSARELA ALTO ALEGRE 4 KG"),
            Map.entry("9", "QUEIJO MUSSARELA FATIADO 3,5 KG"),
            Map.entry("11", "MANTEIGA COMUM SEM SAL 5KG"),
            Map.entry("12", "QUEIJO MUSSARELA FATIADO 1KG"),
            Map.entry("13", "MANTEIGA EXTRA SEM SAL 200G"),
            Map.entry("15", "NATA 3,5 KG"),
            Map.entry("16", "NATA 300GR"),
            Map.entry("18", "QUEIJO COLONIAL ZERO LACTOSE"),
            Map.entry("19", "QUEIJO COLONIAL"),
            Map.entry("24", "QUEIJO PROVOLONE 5KG"),
            Map.entry("32", "MANTEIGA EXTRA COM SAL 200G"),
            Map.entry("35", "QUEIJO MUSSARELA FATIADO 150G"),
            Map.entry("36", "QUEIJO MUSSARELA FATIADO 400G"),
            Map.entry("39", "REQUEIJAO CREMOSO 180G"),
            Map.entry("5055", "MANTEIGA COMUM COM SAL 5KG"),
            Map.entry("5076", "MANTEIGA EXTRA SEM SAL 5KG"),
            Map.entry("5080", "REQUEIJAO CREMOSO 1,5 KG"),
            Map.entry("7845", "MANTEIGA EXTRA COM SAL 500G")
    );

    @Test
    @DisplayName("Valida as 40 descrições das 4 notas reais e preserva códigos, unidades e quantidades na prévia integrada")
    void validaIntegracaoNasQuatroNotasReais() throws Exception {
        String diretorio = System.getProperty("notas.pdf.dir");
        assertNotNull(diretorio, "Configure -Dnotas.pdf.dir para apontar para as notas reais.");
        Path pasta = Path.of(diretorio);
        assertTrue(Files.isDirectory(pasta), "Diretório de PDFs reais não acessível: " + pasta);

        PdfRemessaService pdfService = new PdfRemessaService();
        InterpretadorRemessaService interpretadorFiscal = new InterpretadorRemessaService();
        ExtratorDescricaoCoordenadasService extratorCoordenadas = new ExtratorDescricaoCoordenadasService();
        PreviaRemessaService previaService = new PreviaRemessaService(
                pdfService,
                interpretadorFiscal,
                new EmptyProdutoRepository(),
                extratorCoordenadas
        );

        int totalItens = 0;

        for (String numeroNota : NOTAS_REAIS) {
            Path arquivoPdf = pasta.resolve(numeroNota + ".pdf");
            assertTrue(Files.isRegularFile(arquivoPdf), "PDF não encontrado: " + arquivoPdf);

            byte[] bytes = Files.readAllBytes(arquivoPdf);
            MockMultipartFile multipartFile = new MockMultipartFile(
                    "arquivo", numeroNota + ".pdf", "application/pdf", bytes
            );

            // Antes da integração (somente extrator fiscal)
            String textoExtraido = pdfService.extrairTexto(multipartFile);
            List<Map<String, Object>> itensFiscais = interpretadorFiscal.extrairItens(textoExtraido);

            // Depois da integração (PreviaRemessaService com ExtratorDescricaoCoordenadasService)
            List<PreviaItemRemessaDTO> previaIntegrada = previaService.gerarPrevia(multipartFile);

            assertEquals(
                    itensFiscais.size(),
                    previaIntegrada.size(),
                    "Total de itens na NF " + numeroNota + " deve ser idêntico antes e depois da integração"
            );

            for (int idx = 0; idx < itensFiscais.size(); idx++) {
                totalItens++;
                Map<String, Object> antes = itensFiscais.get(idx);
                PreviaItemRemessaDTO depois = previaIntegrada.get(idx);

                String codigoEsperado = (String) antes.get("codigo");
                String unidadeEsperada = (String) antes.get("unidade");
                BigDecimal quantidadeEsperada = (BigDecimal) antes.get("quantidade");

                // Confirma que código, unidade e quantidade permanecem 100% inalterados
                assertEquals(codigoEsperado, depois.getCodigo(), "Código inalterado no item " + idx + " da NF " + numeroNota);
                assertEquals(unidadeEsperada, depois.getUnidadePdf(), "Unidade inalterada no item " + idx + " da NF " + numeroNota);
                assertEquals(0, quantidadeEsperada.compareTo(depois.getQuantidade()), "Quantidade inalterada no item " + idx + " da NF " + numeroNota);

                // Confirma que a descrição enriquecida por coordenadas corresponde ao nome esperado sem mistura de lote
                String descricaoEsperada = DESCRICOES_ESPERADAS_POR_CODIGO.get(codigoEsperado);
                assertNotNull(descricaoEsperada, "Deve haver descrição esperada mapeada para o código " + codigoEsperado);
                assertEquals(
                        descricaoEsperada,
                        depois.getDescricaoPdf(),
                        "Descrição limpa na NF " + numeroNota + " para o código " + codigoEsperado
                );
                assertFalse(
                        depois.isDescricaoRequerConferencia(),
                        "Item com correspondência confiável por coordenadas não deve exigir flag de fallback"
                );
            }
        }

        assertEquals(40, totalItens, "As 4 notas reais devem totalizar 40 itens validados");
    }

    @Test
    @DisplayName("Extrator por coordenadas retorna lista vazia de forma segura quando o arquivo falha ou não possui layout reconhecido")
    void retornaVazioDeFormaSeguraQuandoFalha() {
        ExtratorDescricaoCoordenadasService service = new ExtratorDescricaoCoordenadasService();
        MockMultipartFile invalido = new MockMultipartFile(
                "arquivo", "invalido.pdf", "application/pdf", "conteudo-nao-pdf".getBytes()
        );
        List<ItemDescricaoCoordenada> resultado = service.extrairItensSeguramente(invalido);
        assertNotNull(resultado);
        assertTrue(resultado.isEmpty());
    }

    private static class EmptyProdutoRepository implements ProdutoRepository {
        @Override public Optional<Produto> findByCodigoFabrica(String codigoFabrica) { return Optional.empty(); }
        @Override public List<Produto> findByCodigoFabricaIn(List<String> codigosFabrica) { return Collections.emptyList(); }
        @Override public void flush() {}
        @Override public <S extends Produto> S saveAndFlush(S entity) { return entity; }
        @Override public <S extends Produto> List<S> saveAllAndFlush(Iterable<S> entities) { return Collections.emptyList(); }
        @Override public void deleteAllInBatch(Iterable<Produto> entities) {}
        @Override public void deleteAllByIdInBatch(Iterable<Long> longs) {}
        @Override public void deleteAllInBatch() {}
        @Override public Produto getOne(Long aLong) { return null; }
        @Override public Produto getById(Long aLong) { return null; }
        @Override public Produto getReferenceById(Long aLong) { return null; }
        @Override public <S extends Produto> Optional<S> findOne(Example<S> example) { return Optional.empty(); }
        @Override public <S extends Produto> List<S> findAll(Example<S> example) { return Collections.emptyList(); }
        @Override public <S extends Produto> List<S> findAll(Example<S> example, Sort sort) { return Collections.emptyList(); }
        @Override public <S extends Produto> Page<S> findAll(Example<S> example, Pageable pageable) { return Page.empty(); }
        @Override public <S extends Produto> long count(Example<S> example) { return 0; }
        @Override public <S extends Produto> boolean exists(Example<S> example) { return false; }
        @Override public <S extends Produto, R> R findBy(Example<S> example, Function<FluentQuery.FetchableFluentQuery<S>, R> queryFunction) { return null; }
        @Override public <S extends Produto> S save(S entity) { return entity; }
        @Override public <S extends Produto> List<S> saveAll(Iterable<S> entities) { return Collections.emptyList(); }
        @Override public Optional<Produto> findById(Long aLong) { return Optional.empty(); }
        @Override public boolean existsById(Long aLong) { return false; }
        @Override public List<Produto> findAll() { return Collections.emptyList(); }
        @Override public List<Produto> findAllById(Iterable<Long> longs) { return Collections.emptyList(); }
        @Override public long count() { return 0; }
        @Override public void deleteById(Long aLong) {}
        @Override public void delete(Produto entity) {}
        @Override public void deleteAllById(Iterable<? extends Long> longs) {}
        @Override public void deleteAll(Iterable<? extends Produto> entities) {}
        @Override public void deleteAll() {}
        @Override public List<Produto> findAll(Sort sort) { return Collections.emptyList(); }
        @Override public Page<Produto> findAll(Pageable pageable) { return Page.empty(); }
    }
}

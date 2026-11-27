package com.isadiforcci.remessa.service;

import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;
import com.isadiforcci.remessa.dto.PreviaItemRemessaDTO;
import com.isadiforcci.remessa.dto.StatusCorrespondencia;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.query.FluentQuery;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class PreviaRemessaServiceTest {

    private FakeProdutoRepository fakeProdutoRepository;
    private PreviaRemessaService previaRemessaService;

    @BeforeEach
    void setUp() {
        fakeProdutoRepository = new FakeProdutoRepository();
        previaRemessaService = new PreviaRemessaService(
                new PdfRemessaService(),
                new InterpretadorRemessaService(),
                fakeProdutoRepository
        );
    }

    @Test
    @DisplayName("Identifica produto cadastrado com unidade correspondente")
    void identificaProdutoCorrespondente() {
        Produto produto = new Produto();
        produto.setId(10L);
        produto.setNome("QUEIJO MUSSARELA");
        produto.setCodigoFabrica("5");
        produto.setUnidade("KG");

        fakeProdutoRepository.salvarFake(produto);

        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of("codigo", "5", "unidade", "KG", "quantidade", new BigDecimal("1222.400"))
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos);

        assertEquals(1, previa.size());
        PreviaItemRemessaDTO item = previa.get(0);
        assertEquals("5", item.getCodigo());
        assertEquals("QUEIJO MUSSARELA", item.getNomeProduto());
        assertEquals(10L, item.getProdutoId());
        assertEquals("KG", item.getUnidadePdf());
        assertEquals("KG", item.getUnidadeCadastrada());
        assertEquals(0, new BigDecimal("1222.400").compareTo(item.getQuantidade()));
        assertEquals(StatusCorrespondencia.CORRESPONDENTE, item.getStatus());
    }

    @Test
    @DisplayName("Identifica produto não cadastrado no sistema")
    void identificaProdutoNaoCadastrado() {
        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of("codigo", "999", "unidade", "UN", "quantidade", new BigDecimal("50.000"))
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos);

        assertEquals(1, previa.size());
        PreviaItemRemessaDTO item = previa.get(0);
        assertEquals("999", item.getCodigo());
        assertNull(item.getNomeProduto());
        assertNull(item.getProdutoId());
        assertEquals("UN", item.getUnidadePdf());
        assertNull(item.getUnidadeCadastrada());
        assertEquals(0, new BigDecimal("50.000").compareTo(item.getQuantidade()));
        assertEquals(StatusCorrespondencia.NAO_CADASTRADO, item.getStatus());
    }

    @Test
    @DisplayName("Identifica divergência quando a unidade do PDF difere da cadastrada")
    void identificaDivergenciaDeUnidade() {
        Produto produto = new Produto();
        produto.setId(20L);
        produto.setNome("REQUEIJAO CREMOSO");
        produto.setCodigoFabrica("5080");
        produto.setUnidade("CX");

        fakeProdutoRepository.salvarFake(produto);

        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of("codigo", "5080", "unidade", "UN", "quantidade", new BigDecimal("360.000"))
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos);

        assertEquals(1, previa.size());
        PreviaItemRemessaDTO item = previa.get(0);
        assertEquals("5080", item.getCodigo());
        assertEquals("REQUEIJAO CREMOSO", item.getNomeProduto());
        assertEquals(20L, item.getProdutoId());
        assertEquals("UN", item.getUnidadePdf());
        assertEquals("CX", item.getUnidadeCadastrada());
        assertEquals(0, new BigDecimal("360.000").compareTo(item.getQuantidade()));
        assertEquals(StatusCorrespondencia.DIVERGENCIA_UNIDADE, item.getStatus());
    }

    @Test
    @DisplayName("Divergência ignora maiúsculas e espaços em branco")
    void unidadeCaseInsensitiveEEspacos() {
        Produto produto = new Produto();
        produto.setId(30L);
        produto.setNome("NATA");
        produto.setCodigoFabrica("16");
        produto.setUnidade(" un ");

        fakeProdutoRepository.salvarFake(produto);

        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of("codigo", "16", "unidade", "UN", "quantidade", new BigDecimal("96.000"))
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos);

        assertEquals(1, previa.size());
        assertEquals(StatusCorrespondencia.CORRESPONDENTE, previa.get(0).getStatus());
    }

    @Test
    @DisplayName("Preserva nome oficial cadastrado e mantém descricaoPdf separada")
    void preservaNomeOficialEMantemDescricaoPdf() {
        Produto produto = new Produto();
        produto.setId(10L);
        produto.setNome("QUEIJO MUSSARELA OFICIAL");
        produto.setCodigoFabrica("5");
        produto.setUnidade("KG");

        fakeProdutoRepository.salvarFake(produto);

        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of(
                        "codigo", "5",
                        "descricao", "QKU LGE LIJOOT MUSSARELA ALTO ALEGRE 4",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("1222.400")
                ),
                Map.of(
                        "codigo", "999",
                        "descricao", "MANTEIGA COM SAL 5KG",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("300.000")
                ),
                Map.of(
                        "codigo", "888",
                        "descricao", "   ",
                        "unidade", "UN",
                        "quantidade", new BigDecimal("10.000")
                )
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos);

        assertEquals(3, previa.size());

        // Cadastrado: mantém nomeProduto oficial e preserva descricaoPdf
        assertEquals("QUEIJO MUSSARELA OFICIAL", previa.get(0).getNomeProduto());
        assertEquals("QKU LGE LIJOOT MUSSARELA ALTO ALEGRE 4", previa.get(0).getDescricaoPdf());

        // Não cadastrado com descrição legível: nomeProduto null e descricaoPdf preenchida
        assertNull(previa.get(1).getNomeProduto());
        assertEquals("MANTEIGA COM SAL 5KG", previa.get(1).getDescricaoPdf());

        // Não cadastrado com descrição vazia/ilegível: ambos null sem inventar nome
        assertNull(previa.get(2).getNomeProduto());
        assertNull(previa.get(2).getDescricaoPdf());
    }

    @Test
    @DisplayName("Enriquece descricaoPdf por código e ocorrência respeitando códigos repetidos")
    void enriqueceDescricaoPorCodigoEOcorrenciaComCodigosRepetidos() {
        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of(
                        "codigo", "5",
                        "descricao", "QKU LOTE 1 EMBARALHADO",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("500.000")
                ),
                Map.of(
                        "codigo", "16",
                        "descricao", "N96ATA 300GR",
                        "unidade", "UN",
                        "quantidade", new BigDecimal("96.000")
                ),
                Map.of(
                        "codigo", "5",
                        "descricao", "QKU LOTE 2 EMBARALHADO",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("700.000")
                )
        );

        List<ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada> itensCoordenadas = List.of(
                new ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada(
                        "5", "04061010", "QUEIJO MUSSARELA ALTO ALEGRE 4 KG", 1, 467.72f
                ),
                new ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada(
                        "16", "04022130", "NATA 300GR", 1, 495.84f
                ),
                new ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada(
                        "5", "04061010", "QUEIJO MUSSARELA ESPECIAL 4 KG", 2, 155.01f
                )
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(itensExtraidos, itensCoordenadas);

        assertEquals(3, previa.size());

        assertEquals("5", previa.get(0).getCodigo());
        assertEquals("QUEIJO MUSSARELA ALTO ALEGRE 4 KG", previa.get(0).getDescricaoPdf());
        assertFalse(previa.get(0).isDescricaoRequerConferencia());

        assertEquals("16", previa.get(1).getCodigo());
        assertEquals("NATA 300GR", previa.get(1).getDescricaoPdf());
        assertFalse(previa.get(1).isDescricaoRequerConferencia());

        assertEquals("5", previa.get(2).getCodigo());
        assertEquals("QUEIJO MUSSARELA ESPECIAL 4 KG", previa.get(2).getDescricaoPdf());
        assertFalse(previa.get(2).isDescricaoRequerConferencia());
    }

    @Test
    @DisplayName("Usa fallback textual e sinaliza conferência quando coordenadas falham ou ocorrências divergem")
    void usaFallbackESinalizaConferenciaQuandoCoordenadasFalhamOuDivergem() {
        List<Map<String, Object>> itensExtraidos = List.of(
                Map.of(
                        "codigo", "5",
                        "descricao", "QKU MUSSARELA FALLBACK 1",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("500.000")
                ),
                Map.of(
                        "codigo", "5",
                        "descricao", "QKU MUSSARELA FALLBACK 2",
                        "unidade", "KG",
                        "quantidade", new BigDecimal("700.000")
                ),
                Map.of(
                        "codigo", "99",
                        "descricao", "PRODUTO SEM COORDENADA",
                        "unidade", "UN",
                        "quantidade", new BigDecimal("10.000")
                )
        );

        // Apenas 1 ocorrência de "5" nas coordenadas para 2 ocorrências fiscais de "5" -> correspondência ambígua
        List<ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada> itensCoordenadasIncompletos = List.of(
                new ExtratorDescricaoCoordenadasService.ItemDescricaoCoordenada(
                        "5", "04061010", "QUEIJO MUSSARELA ALTO ALEGRE 4 KG", 1, 467.72f
                )
        );

        List<PreviaItemRemessaDTO> previa = previaRemessaService.conciliarItens(
                itensExtraidos,
                itensCoordenadasIncompletos
        );

        assertEquals(3, previa.size());

        assertEquals("QKU MUSSARELA FALLBACK 1", previa.get(0).getDescricaoPdf());
        assertTrue(previa.get(0).isDescricaoRequerConferencia());

        assertEquals("QKU MUSSARELA FALLBACK 2", previa.get(1).getDescricaoPdf());
        assertTrue(previa.get(1).isDescricaoRequerConferencia());

        assertEquals("PRODUTO SEM COORDENADA", previa.get(2).getDescricaoPdf());
        assertTrue(previa.get(2).isDescricaoRequerConferencia());
    }

    // Implementação fake simples em memória para ProdutoRepository sem necessidade de Mockito/bytecode injection
    private static class FakeProdutoRepository implements ProdutoRepository {
        private final Map<String, Produto> porCodigo = new HashMap<>();

        void salvarFake(Produto produto) {
            porCodigo.put(produto.getCodigoFabrica(), produto);
        }

        @Override
        public Optional<Produto> findByCodigoFabrica(String codigoFabrica) {
            return Optional.ofNullable(porCodigo.get(codigoFabrica));
        }

        @Override
        public List<Produto> findByCodigoFabricaIn(List<String> codigosFabrica) {
            List<Produto> lista = new ArrayList<>();
            for (String c : codigosFabrica) {
                if (porCodigo.containsKey(c)) {
                    lista.add(porCodigo.get(c));
                }
            }
            return lista;
        }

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

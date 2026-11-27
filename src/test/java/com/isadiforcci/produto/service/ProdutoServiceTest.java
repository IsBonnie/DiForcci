package com.isadiforcci.produto.service;

import com.isadiforcci.produto.controller.ProdutoController;
import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.query.FluentQuery;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class ProdutoServiceTest {

    private FakeProdutoRepository fakeRepository;
    private ProdutoService produtoService;
    private ProdutoController produtoController;

    @BeforeEach
    void setUp() {
        fakeRepository = new FakeProdutoRepository();
        produtoService = new ProdutoService(fakeRepository, new JdbcTemplate());
        produtoController = new ProdutoController(produtoService);
    }

    @Test
    @DisplayName("Cadastra produto válido com código de fábrica, nome, unidade e NCM")
    void cadastraProdutoValidoComCodigoFabrica() {
        Produto novo = new Produto();
        novo.setNome("  QUEIJO PRATO LANCHE 3KG  ");
        novo.setCodigoFabrica(" 502 ");
        novo.setUnidade(" kg ");
        novo.setNcm(" 04061090 ");

        Produto salvo = produtoController.salvar(novo);

        assertNotNull(salvo.getId());
        assertEquals("QUEIJO PRATO LANCHE 3KG", salvo.getNome());
        assertEquals("502", salvo.getCodigoFabrica());
        assertEquals("KG", salvo.getUnidade());
        assertEquals("04061090", salvo.getNcm());
    }

    @Test
    @DisplayName("Permite cadastro sem código de fábrica (normaliza string em branco para null)")
    void cadastraProdutoSemCodigoFabrica() {
        Produto novo = new Produto();
        novo.setNome("QUEIJO MUSSARELA FATIADO 1KG");
        novo.setCodigoFabrica("   ");
        novo.setUnidade("KG");
        novo.setNcm("04061010");

        Produto salvo = produtoController.salvar(novo);

        assertNotNull(salvo.getId());
        assertNull(salvo.getCodigoFabrica());
        assertEquals("QUEIJO MUSSARELA FATIADO 1KG", salvo.getNome());
    }

    @Test
    @DisplayName("Bloqueia cadastro com código de fábrica duplicado retornando HTTP 409 CONFLICT")
    void bloqueiaCadastroComCodigoFabricaDuplicado() {
        Produto existente = new Produto();
        existente.setNome("QUEIJO PROVOLONE 5KG");
        existente.setCodigoFabrica("24");
        existente.setUnidade("KG");
        existente.setNcm("04061090");
        produtoController.salvar(existente);

        Produto duplicado = new Produto();
        duplicado.setNome("OUTRO PRODUTO COM MESMO CODIGO");
        duplicado.setCodigoFabrica("24");
        duplicado.setUnidade("UN");
        duplicado.setNcm("04061010");

        ResponseStatusException excecao = assertThrows(
                ResponseStatusException.class,
                () -> produtoController.salvar(duplicado)
        );

        assertEquals(HttpStatus.CONFLICT, excecao.getStatusCode());
        assertNotNull(excecao.getReason());
        assertTrue(excecao.getReason().contains("24"));
        assertTrue(excecao.getReason().contains("QUEIJO PROVOLONE 5KG"));

        ResponseEntity<Map<String, String>> respostaHttp = produtoController.tratarErroStatus(excecao);
        assertEquals(HttpStatus.CONFLICT, respostaHttp.getStatusCode());
        assertNotNull(respostaHttp.getBody());
        assertTrue(respostaHttp.getBody().get("erro").contains("24"));
    }

    @Test
    @DisplayName("Permite editar o próprio produto mantendo o mesmo código de fábrica sem erro 409")
    void permiteEditarProprioProdutoMantendoCodigoFabrica() {
        Produto original = new Produto();
        original.setNome("QUEIJO PROVOLONE 5KG");
        original.setCodigoFabrica("24");
        original.setUnidade("KG");
        original.setNcm("04061090");
        Produto salvo = produtoController.salvar(original);

        Produto dadosEdicao = new Produto();
        dadosEdicao.setNome("QUEIJO PROVOLONE DEFUMADO 5KG");
        dadosEdicao.setCodigoFabrica("24");
        dadosEdicao.setUnidade("KG");
        dadosEdicao.setNcm("04061090");

        ResponseEntity<Produto> resposta = produtoController.editar(salvo.getId(), dadosEdicao);

        assertEquals(HttpStatus.OK, resposta.getStatusCode());
        assertNotNull(resposta.getBody());
        assertEquals(salvo.getId(), resposta.getBody().getId());
        assertEquals("QUEIJO PROVOLONE DEFUMADO 5KG", resposta.getBody().getNome());
        assertEquals("24", resposta.getBody().getCodigoFabrica());
    }

    @Test
    @DisplayName("Bloqueia edição quando tenta atribuir código de fábrica pertencente a outro produto")
    void bloqueiaEdicaoComCodigoFabricaDeOutroProduto() {
        Produto prod1 = new Produto();
        prod1.setNome("QUEIJO PROVOLONE 5KG");
        prod1.setCodigoFabrica("24");
        prod1.setUnidade("KG");
        prod1.setNcm("04061090");
        produtoController.salvar(prod1);

        Produto prod2 = new Produto();
        prod2.setNome("REQUEIJAO CREMOSO");
        prod2.setCodigoFabrica("5080");
        prod2.setUnidade("CX");
        prod2.setNcm("04061010");
        Produto salvo2 = produtoController.salvar(prod2);

        Produto tentativaConflito = new Produto();
        tentativaConflito.setNome("REQUEIJAO CREMOSO");
        tentativaConflito.setCodigoFabrica("24");
        tentativaConflito.setUnidade("CX");
        tentativaConflito.setNcm("04061010");

        ResponseStatusException excecao = assertThrows(
                ResponseStatusException.class,
                () -> produtoController.editar(salvo2.getId(), tentativaConflito)
        );

        assertEquals(HttpStatus.CONFLICT, excecao.getStatusCode());
        assertTrue(excecao.getReason().contains("24"));
    }

    @Test
    @DisplayName("Rejeita nome acima de 150 caracteres ou código de fábrica acima de 30 caracteres")
    void validaLimitesDeTamanhoDosCampos() {
        Produto nomeLongo = new Produto();
        nomeLongo.setNome("A".repeat(151));
        nomeLongo.setCodigoFabrica("10");
        nomeLongo.setUnidade("KG");
        nomeLongo.setNcm("04061010");

        ResponseStatusException erroNome = assertThrows(
                ResponseStatusException.class,
                () -> produtoController.salvar(nomeLongo)
        );
        assertEquals(HttpStatus.BAD_REQUEST, erroNome.getStatusCode());

        Produto codigoLongo = new Produto();
        codigoLongo.setNome("PRODUTO VALIDO");
        codigoLongo.setCodigoFabrica("9".repeat(31));
        codigoLongo.setUnidade("KG");
        codigoLongo.setNcm("04061010");

        ResponseStatusException erroCodigo = assertThrows(
                ResponseStatusException.class,
                () -> produtoController.salvar(codigoLongo)
        );
        assertEquals(HttpStatus.BAD_REQUEST, erroCodigo.getStatusCode());
    }

    private static class FakeProdutoRepository implements ProdutoRepository {
        private final Map<Long, Produto> porId = new LinkedHashMap<>();
        private long sequenciaId = 1L;

        @Override
        public <S extends Produto> S save(S entity) {
            if (entity.getId() == null) {
                entity.setId(sequenciaId++);
            }
            Produto copia = new Produto();
            copia.setId(entity.getId());
            copia.setNome(entity.getNome());
            copia.setCodigoFabrica(entity.getCodigoFabrica());
            copia.setUnidade(entity.getUnidade());
            copia.setNcm(entity.getNcm());
            copia.setQuantidade(entity.getQuantidade());
            copia.setRemessa(entity.getRemessa());
            porId.put(copia.getId(), copia);
            return entity;
        }

        @Override
        public Optional<Produto> findById(Long id) {
            Produto p = porId.get(id);
            if (p == null) {
                return Optional.empty();
            }
            Produto copia = new Produto();
            copia.setId(p.getId());
            copia.setNome(p.getNome());
            copia.setCodigoFabrica(p.getCodigoFabrica());
            copia.setUnidade(p.getUnidade());
            copia.setNcm(p.getNcm());
            copia.setQuantidade(p.getQuantidade());
            copia.setRemessa(p.getRemessa());
            return Optional.of(copia);
        }

        @Override
        public Optional<Produto> findByCodigoFabrica(String codigoFabrica) {
            if (codigoFabrica == null) {
                return Optional.empty();
            }
            return porId.values().stream()
                    .filter(p -> codigoFabrica.equals(p.getCodigoFabrica()))
                    .findFirst();
        }

        @Override
        public List<Produto> findByCodigoFabricaIn(List<String> codigosFabrica) {
            if (codigosFabrica == null) {
                return Collections.emptyList();
            }
            return porId.values().stream()
                    .filter(p -> p.getCodigoFabrica() != null && codigosFabrica.contains(p.getCodigoFabrica()))
                    .toList();
        }

        @Override public List<Produto> findAll() { return new ArrayList<>(porId.values()); }
        @Override public void flush() {}
        @Override public <S extends Produto> S saveAndFlush(S entity) { return save(entity); }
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
        @Override public <S extends Produto> List<S> saveAll(Iterable<S> entities) { return Collections.emptyList(); }
        @Override public boolean existsById(Long aLong) { return porId.containsKey(aLong); }
        @Override public List<Produto> findAllById(Iterable<Long> longs) { return Collections.emptyList(); }
        @Override public long count() { return porId.size(); }
        @Override public void deleteById(Long aLong) { porId.remove(aLong); }
        @Override public void delete(Produto entity) { if (entity != null) porId.remove(entity.getId()); }
        @Override public void deleteAllById(Iterable<? extends Long> longs) {}
        @Override public void deleteAll(Iterable<? extends Produto> entities) {}
        @Override public void deleteAll() { porId.clear(); }
        @Override public List<Produto> findAll(Sort sort) { return findAll(); }
        @Override public Page<Produto> findAll(Pageable pageable) { return Page.empty(); }
    }
}

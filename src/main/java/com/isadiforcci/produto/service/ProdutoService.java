package com.isadiforcci.produto.service;

import com.isadiforcci.produto.model.Produto;
import com.isadiforcci.produto.repository.ProdutoRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
public class ProdutoService {

    private static final int TAMANHO_MAX_NOME = 150;
    private static final int TAMANHO_MAX_CODIGO_FABRICA = 30;
    private static final int TAMANHO_MAX_UNIDADE = 20;
    private static final int TAMANHO_MAX_NCM = 20;

    private final ProdutoRepository repository;
    private final JdbcTemplate jdbcTemplate;

    public ProdutoService(
            ProdutoRepository repository,
            JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Produto> listarTodos() {
        return repository.findAll();
    }

    public Produto buscarPorId(Long id) {
        return repository.findById(id).orElse(null);
    }

    @Transactional
    public Produto salvar(Produto produto) {
        validarENormalizarProduto(produto);
        verificarDuplicidadeCodigoFabrica(produto);
        return repository.save(produto);
    }

    private void validarENormalizarProduto(Produto produto) {
        if (produto == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Os dados do produto são obrigatórios."
            );
        }

        String nome = produto.getNome() != null ? produto.getNome().trim() : "";
        if (nome.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O nome do produto é obrigatório."
            );
        }
        if (nome.length() > TAMANHO_MAX_NOME) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O nome do produto deve ter no máximo " + TAMANHO_MAX_NOME + " caracteres."
            );
        }
        produto.setNome(nome);

        String unidade = produto.getUnidade() != null ? produto.getUnidade().trim().toUpperCase() : "";
        if (unidade.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A unidade de medida é obrigatória."
            );
        }
        if (unidade.length() > TAMANHO_MAX_UNIDADE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "A unidade deve ter no máximo " + TAMANHO_MAX_UNIDADE + " caracteres."
            );
        }
        produto.setUnidade(unidade);

        String ncm = produto.getNcm() != null ? produto.getNcm().trim() : "";
        if (ncm.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O NCM do produto é obrigatório."
            );
        }
        if (ncm.length() > TAMANHO_MAX_NCM || !ncm.matches("\\d{8}")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "O NCM deve conter exatamente 8 dígitos numéricos."
            );
        }
        produto.setNcm(ncm);

        if (produto.getCodigoFabrica() != null) {
            String codigo = produto.getCodigoFabrica().trim();
            if (codigo.isEmpty()) {
                produto.setCodigoFabrica(null);
            } else {
                if (codigo.length() > TAMANHO_MAX_CODIGO_FABRICA) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "O código de fábrica deve ter no máximo " + TAMANHO_MAX_CODIGO_FABRICA + " caracteres."
                    );
                }
                produto.setCodigoFabrica(codigo);
            }
        }
    }

    private void verificarDuplicidadeCodigoFabrica(Produto produto) {
        String codigo = produto.getCodigoFabrica();
        if (codigo == null || codigo.isBlank()) {
            return;
        }

        Optional<Produto> existenteOpt = repository.findByCodigoFabrica(codigo);
        if (existenteOpt.isPresent()) {
            Produto existente = existenteOpt.get();
            boolean mesmoRegistro = produto.getId() != null
                    && existente.getId() != null
                    && produto.getId().equals(existente.getId());

            if (!mesmoRegistro) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Já existe um produto cadastrado com o código de fábrica \""
                                + codigo + "\" (" + existente.getNome() + ")."
                );
            }
        }
    }

    @Transactional
    public void excluir(Long id) {

        Produto produto = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Produto não encontrado."
                ));

        if (produto.getRemessa() != null
                && !produto.getRemessa().isBlank()) {
            bloquearExclusao();
        }

        if (produto.getQuantidade() != null
                && produto.getQuantidade().compareTo(BigDecimal.ZERO) != 0) {
            bloquearExclusao();
        }

        Long totalRemessas = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM itens_remessa WHERE produto_id = ?",
                Long.class,
                id
        );

        Long totalDevolucoes = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM itens_devolucao WHERE produto_id = ?",
                Long.class,
                id
        );

        if ((totalRemessas != null && totalRemessas > 0)
                || (totalDevolucoes != null && totalDevolucoes > 0)) {
            bloquearExclusao();
        }

        try {
            repository.delete(produto);
            repository.flush();
        } catch (DataIntegrityViolationException erro) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Este produto possui registros relacionados e não pode ser excluído."
            );
        }
    }

    private void bloquearExclusao() {
        throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Este produto possui remessa, quantidade ou histórico vinculado e não pode ser excluído."
        );
    }
}
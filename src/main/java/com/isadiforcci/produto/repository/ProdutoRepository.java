package com.isadiforcci.produto.repository;

import com.isadiforcci.produto.model.Produto;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProdutoRepository extends JpaRepository<Produto, Long> {

    Optional<Produto> findByCodigoFabrica(String codigoFabrica);

    List<Produto> findByCodigoFabricaIn(List<String> codigosFabrica);
}
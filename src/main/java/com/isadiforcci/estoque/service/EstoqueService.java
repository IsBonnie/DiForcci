package com.isadiforcci.estoque.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class EstoqueService {

    private final JdbcTemplate jdbcTemplate;

    public EstoqueService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> listarEstoque() {

        String sql = """
            SELECT
                lote_id,
                numero_remessa,
                produto_id,
                codigo_fabrica,
                produto,
                numero_lote,
                data_validade,
                unidade,
                saldo_atual
            FROM vw_estoque_lotes
            ORDER BY produto, data_validade
            """;

        List<Map<String, Object>> linhas = jdbcTemplate.queryForList(sql);
        List<Map<String, Object>> resultado = new ArrayList<>(linhas.size());

        for (Map<String, Object> linha : linhas) {
            Map<String, Object> item = new LinkedHashMap<>(linha);
            item.putIfAbsent("loteId", linha.get("lote_id"));
            item.putIfAbsent("numeroRemessa", linha.get("numero_remessa"));
            item.putIfAbsent("produtoId", linha.get("produto_id"));
            item.putIfAbsent("codigoFabrica", linha.get("codigo_fabrica"));
            item.putIfAbsent("numeroLote", linha.get("numero_lote"));
            Object dataVal = linha.get("data_validade");
            item.putIfAbsent("dataValidade", dataVal != null ? dataVal.toString() : null);
            item.putIfAbsent("saldoAtual", linha.get("saldo_atual"));
            resultado.add(item);
        }

        return resultado;
    }
}
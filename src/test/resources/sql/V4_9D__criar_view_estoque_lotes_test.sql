-- =================================================================================
-- FASE 4.9D.1 — Script Reproduzível de Preparação da View de Estoque para Testes
-- Alvo: EXCLUSIVAMENTE schema isolado diforcci_test
-- Usuário de execução: diforcci_test_user@localhost (sem DEFINER root, sem referência a diforcci)
-- =================================================================================

CREATE OR REPLACE SQL SECURITY INVOKER VIEW vw_estoque_lotes AS
SELECT
    lr.id AS lote_id,
    r.numero AS numero_remessa,
    p.id AS produto_id,
    p.codigo_fabrica AS codigo_fabrica,
    p.nome AS produto,
    lr.numero_lote AS numero_lote,
    lr.data_validade AS data_validade,
    p.unidade AS unidade,
    COALESCE(
        SUM(
            CASE
                WHEN me.tipo IN ('ENTRADA', 'AJUSTE_ENTRADA') THEN me.quantidade
                WHEN me.tipo IN ('SAIDA', 'DEVOLUCAO', 'AJUSTE_SAIDA') THEN -(me.quantidade)
                ELSE 0
            END
        ),
        0
    ) AS saldo_atual
FROM lotes_remessa lr
JOIN itens_remessa ir ON ir.id = lr.item_remessa_id
JOIN remessas r ON r.id = ir.remessa_id
JOIN produtos p ON p.id = ir.produto_id
LEFT JOIN movimentacoes_estoque me ON me.lote_remessa_id = lr.id
GROUP BY
    lr.id,
    r.numero,
    p.id,
    p.codigo_fabrica,
    p.nome,
    lr.numero_lote,
    lr.data_validade,
    p.unidade;

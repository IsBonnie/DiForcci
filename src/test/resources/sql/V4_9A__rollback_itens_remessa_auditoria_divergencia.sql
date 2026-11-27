-- =============================================================================
-- PROJETO DIFORCCI — FASE 4.9A
-- Script de Recuperação / Rollback Reverso de Esquema: itens_remessa
-- Aviso: Executar somente caso seja necessário reverter o DDL da Fase 4.9A
--        e não existam registros de divergência resolvida que precisem ser retidos.
-- =============================================================================

ALTER TABLE `itens_remessa`
    DROP CHECK `chk_itens_remessa_auditoria_divergencia_diforcci`,
    DROP CHECK `chk_itens_remessa_identificacao_nf_diforcci`,
    DROP INDEX `uk_itens_remessa_remessa_cod_ocorrencia_diforcci`,
    DROP INDEX `uk_itens_remessa_remessa_ordem_diforcci`,
    DROP COLUMN `data_resolucao_divergencia`,
    DROP COLUMN `divergencia_resolvida_por`,
    DROP COLUMN `justificativa_divergencia`,
    DROP COLUMN `divergencia_resolvida`,
    DROP COLUMN `unidade_original_nf`,
    DROP COLUMN `ocorrencia_codigo_nf`,
    DROP COLUMN `ordem_item_nf`,
    DROP COLUMN `codigo_fabrica_original_nf`;

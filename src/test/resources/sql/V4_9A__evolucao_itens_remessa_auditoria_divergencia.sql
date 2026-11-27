-- =============================================================================
-- PROJETO DIFORCCI — FASE 4.9A
-- Script Versionável de Migração de Esquema: Evolução de itens_remessa
-- Objetivo: Suportar resolução auditável de divergência de unidade de medida
--           e preservação histórica da identificação fiscal do item na NF.
--
-- CONVENÇÕES E GARANTIAS:
-- 1. Compatibilidade retroativa: todas as novas colunas possuem DEFAULT NULL ou
--    DEFAULT 0, não inventando informações fiscais para registros legados.
-- 2. Timestamps: data_resolucao_divergencia deve ser gravada sempre em UTC
--    (gerada no servidor via Clock.systemUTC() / ZoneOffset.UTC).
-- 3. Identificador do responsável: divergencia_resolvida_por dimensionado como
--    VARCHAR(150) para comportar integralmente usuarios.email (VARCHAR(150)).
-- 4. Atomicidade DDL: todas as alterações na tabela itens_remessa são aplicadas
--    em uma única instrução ALTER TABLE.
-- =============================================================================

ALTER TABLE `itens_remessa`
    ADD COLUMN `codigo_fabrica_original_nf` VARCHAR(30) NULL DEFAULT NULL
        COMMENT 'Código de fábrica original extraído da NF no ato do recebimento'
        AFTER `produto_id`,
    ADD COLUMN `ordem_item_nf` INT NULL DEFAULT NULL
        COMMENT 'Ordem sequencial (1..N) da linha do item na NF'
        AFTER `codigo_fabrica_original_nf`,
    ADD COLUMN `ocorrencia_codigo_nf` INT NULL DEFAULT NULL
        COMMENT 'Número da ocorrência (1..K) daquele código de fábrica na mesma NF'
        AFTER `ordem_item_nf`,
    ADD COLUMN `unidade_original_nf` VARCHAR(20) NULL DEFAULT NULL
        COMMENT 'Unidade de medida fiscal original informada pelo fornecedor na NF'
        AFTER `unidade`,
    ADD COLUMN `divergencia_resolvida` TINYINT(1) NOT NULL DEFAULT 0
        COMMENT 'Indica se houve resolução manual de divergência de unidade (0=Não, 1=Sim)'
        AFTER `unidade_original_nf`,
    ADD COLUMN `justificativa_divergencia` VARCHAR(500) NULL DEFAULT NULL
        COMMENT 'Justificativa obrigatória informada pelo administrador na resolução'
        AFTER `divergencia_resolvida`,
    ADD COLUMN `divergencia_resolvida_por` VARCHAR(150) NULL DEFAULT NULL
        COMMENT 'Identificador (email VARCHAR(150)) do administrador autenticado que resolveu'
        AFTER `justificativa_divergencia`,
    ADD COLUMN `data_resolucao_divergencia` DATETIME NULL DEFAULT NULL
        COMMENT 'Data e hora da resolução armazenada estritamente em UTC'
        AFTER `divergencia_resolvida_por`,
    ADD UNIQUE KEY `uk_itens_remessa_remessa_ordem_diforcci` (`remessa_id`, `ordem_item_nf`),
    ADD UNIQUE KEY `uk_itens_remessa_remessa_cod_ocorrencia_diforcci` (`remessa_id`, `codigo_fabrica_original_nf`, `ocorrencia_codigo_nf`),
    ADD CONSTRAINT `chk_itens_remessa_identificacao_nf_diforcci` CHECK (
        (
            `codigo_fabrica_original_nf` IS NULL
            AND `ordem_item_nf` IS NULL
            AND `ocorrencia_codigo_nf` IS NULL
        )
        OR (
            `codigo_fabrica_original_nf` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`codigo_fabrica_original_nf`)) > 0
            AND `ordem_item_nf` IS NOT NULL
            AND `ordem_item_nf` > 0
            AND `ocorrencia_codigo_nf` IS NOT NULL
            AND `ocorrencia_codigo_nf` > 0
        )
    ),
    ADD CONSTRAINT `chk_itens_remessa_auditoria_divergencia_diforcci` CHECK (
        (
            `divergencia_resolvida` = 0
            AND `justificativa_divergencia` IS NULL
            AND `divergencia_resolvida_por` IS NULL
            AND `data_resolucao_divergencia` IS NULL
            AND (
                `unidade_original_nf` IS NULL
                OR (
                    CHAR_LENGTH(TRIM(`unidade_original_nf`)) > 0
                    AND UPPER(TRIM(`unidade_original_nf`)) = UPPER(TRIM(`unidade`))
                )
            )
        )
        OR (
            `divergencia_resolvida` = 1
            AND `unidade_original_nf` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`unidade_original_nf`)) > 0
            AND UPPER(TRIM(`unidade_original_nf`)) <> UPPER(TRIM(`unidade`))
            AND `justificativa_divergencia` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`justificativa_divergencia`)) >= 10
            AND `divergencia_resolvida_por` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`divergencia_resolvida_por`)) > 0
            AND `data_resolucao_divergencia` IS NOT NULL
        )
    );

-- Somente metadados. A prévia não cria uma importação nem grava leituras.
ALTER TABLE labs.assistencia_evento
    DROP CONSTRAINT assistencia_evento_operacao,
    ADD CONSTRAINT assistencia_evento_operacao CHECK (
        (recurso IN ('visor_max','visor_min') AND resultado IN ('sugestao','sem_leitura')) OR
        (recurso='serie_cq' AND resultado='resumo') OR
        (recurso='chat' AND resultado IN ('gerado','guia')) OR
        (recurso='voz' AND resultado IN ('transcrito','sem_leitura')) OR
        (recurso='causas' AND resultado='investigacao') OR
        (recurso IN ('lote','deriva','prioridades') AND resultado='consulta')
    );

-- A versão anterior classifica todo recurso desconhecido como visor.
-- Substituir apenas esse ramo preserva também as fontes de outros módulos.
ALTER VIEW labs.auditoria RENAME TO auditoria_antes_triagem;
CREATE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_antes_triagem WHERE fonte <> 'ia_visor'
UNION ALL
SELECT a.organizacao_id,a.unidade_id,a.instante,p.identidade,
       CASE recurso WHEN 'lote' THEN 'ia_lote' WHEN 'deriva' THEN 'ia_deriva'
            WHEN 'prioridades' THEN 'ia_prioridades' ELSE 'ia_visor' END,
       CASE WHEN recurso='lote' THEN 'Prévia de lote de CQ'
            WHEN recurso='deriva' THEN 'Análise de deriva de CQ'
            WHEN recurso='prioridades' THEN 'Consulta de prioridades'
            WHEN resultado='sem_leitura' THEN 'Visor sem leitura'
            WHEN recurso='visor_max' THEN 'Sugestão de leitura · Máxima / geral'
            ELSE 'Sugestão de leitura · Mínima' END,
       a.id::text,NULL,
       CASE WHEN recurso IN ('lote','deriva') THEN 'controle_qualidade'
            WHEN recurso='prioridades' THEN 'geral' ELSE 'manutencao_temperaturas' END
FROM labs.assistencia_evento a JOIN admin.vinculo v ON v.id=a.vinculo_id AND v.organizacao_id=a.organizacao_id
JOIN admin.pessoa p ON p.id=v.pessoa_id
WHERE recurso IN ('lote','deriva','prioridades','visor_max','visor_min');

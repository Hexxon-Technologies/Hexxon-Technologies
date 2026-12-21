-- Somente metadados dos resumos executivos. Nunca registra dados clínicos, arquivos ou textos gerados.
ALTER TABLE labs.assistencia_evento
    ALTER COLUMN unidade_id DROP NOT NULL,
    DROP CONSTRAINT assistencia_evento_operacao,
    ADD CONSTRAINT assistencia_evento_operacao CHECK (
        (unidade_id IS NOT NULL OR recurso='resumo_auditoria') AND (
            (recurso IN ('visor_max','visor_min') AND resultado IN ('sugestao','sem_leitura')) OR
            (recurso='serie_cq' AND resultado='resumo') OR
            (recurso='chat' AND resultado IN ('gerado','guia')) OR
            (recurso='voz' AND resultado IN ('transcrito','sem_leitura')) OR
            (recurso='causas' AND resultado='investigacao') OR
            (recurso IN ('lote','deriva','prioridades') AND resultado='consulta') OR
            (recurso IN ('resumo_painel','resumo_auditoria') AND resultado IN ('gerado','guia'))
        )
    );

-- Acrescenta os resumos executivos sem alterar as fontes existentes de outros módulos.
ALTER VIEW labs.auditoria RENAME TO auditoria_antes_resumos;
CREATE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_antes_resumos
UNION ALL
SELECT a.organizacao_id,a.unidade_id,a.instante,p.identidade,
       CASE recurso WHEN 'resumo_painel' THEN 'ia_painel' ELSE 'ia_auditoria' END,
       CASE WHEN recurso='resumo_painel' THEN
                CASE resultado WHEN 'gerado' THEN 'Resumo do painel gerado' ELSE 'Resumo estruturado do painel' END
            ELSE
                CASE resultado WHEN 'gerado' THEN 'Resumo da auditoria gerado' ELSE 'Resumo estruturado da auditoria' END
       END,
       a.id::text,NULL,
       CASE WHEN recurso='resumo_auditoria' AND a.unidade_id IS NULL THEN 'organizacao' ELSE 'geral' END
FROM labs.assistencia_evento a JOIN admin.vinculo v ON v.id=a.vinculo_id AND v.organizacao_id=a.organizacao_id
JOIN admin.pessoa p ON p.id=v.pessoa_id
WHERE recurso IN ('resumo_painel','resumo_auditoria');

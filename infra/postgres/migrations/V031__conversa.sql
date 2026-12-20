-- Mesma trilha de V030. O texto e o áudio nunca integram o evento.
ALTER TABLE labs.assistencia_evento
    DROP CONSTRAINT assistencia_evento_recurso_check,
    DROP CONSTRAINT assistencia_evento_resultado_check,
    ADD CONSTRAINT assistencia_evento_operacao CHECK (
        (recurso IN ('visor_max','visor_min') AND resultado IN ('sugestao','sem_leitura')) OR
        (recurso='serie_cq' AND resultado='resumo') OR
        (recurso='chat' AND resultado IN ('gerado','guia')) OR
        (recurso='voz' AND resultado IN ('transcrito','sem_leitura')) OR
        (recurso='causas' AND resultado='investigacao')
    );
CREATE OR REPLACE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_v029
UNION ALL
SELECT a.organizacao_id,a.unidade_id,a.instante,p.identidade,
       CASE recurso WHEN 'serie_cq' THEN 'ia_cq' WHEN 'causas' THEN 'ia_causas'
            WHEN 'voz' THEN 'ia_voz' WHEN 'chat' THEN 'ia_chat' ELSE 'ia_visor' END,
       CASE WHEN recurso='serie_cq' THEN 'Resumo da série de CQ'
            WHEN recurso='causas' THEN 'Investigação de uma medição de CQ'
            WHEN recurso='chat' THEN CASE resultado WHEN 'gerado' THEN 'Resposta gerada' ELSE 'Consulta ao guia' END
            WHEN recurso='voz' THEN CASE resultado WHEN 'transcrito' THEN 'Transcrição de voz' ELSE 'Fala não identificada' END
            WHEN resultado='sem_leitura' THEN 'Visor sem leitura'
            WHEN recurso='visor_max' THEN 'Sugestão de leitura · Máxima / geral'
            ELSE 'Sugestão de leitura · Mínima' END,
       a.id::text,NULL,
       CASE WHEN recurso IN ('serie_cq','causas') THEN 'controle_qualidade'
            WHEN recurso IN ('voz','chat') THEN 'geral' ELSE 'manutencao_temperaturas' END
FROM labs.assistencia_evento a JOIN admin.vinculo v ON v.id=a.vinculo_id AND v.organizacao_id=a.organizacao_id
JOIN admin.pessoa p ON p.id=v.pessoa_id;

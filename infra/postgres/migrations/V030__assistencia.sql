-- Não armazena pixels, texto reconhecido ou resultados de CQ.
CREATE TABLE labs.assistencia_evento (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    alvo uuid NOT NULL,
    recurso text NOT NULL CHECK (recurso IN ('visor_max','visor_min','serie_cq')),
    resultado text NOT NULL CHECK (resultado IN ('sugestao','sem_leitura','resumo')),
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);
CREATE INDEX assistencia_unidade ON labs.assistencia_evento(organizacao_id,unidade_id,instante DESC);
ALTER VIEW labs.auditoria RENAME TO auditoria_v029;
CREATE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_v029
UNION ALL
SELECT a.organizacao_id,a.unidade_id,a.instante,p.identidade,
       CASE WHEN recurso='serie_cq' THEN 'ia_cq' ELSE 'ia_visor' END,
       CASE WHEN recurso='serie_cq' THEN 'Resumo da série de CQ'
            WHEN resultado='sem_leitura' THEN 'Visor sem leitura'
            WHEN recurso='visor_max' THEN 'Sugestão de leitura · Máxima / geral'
            ELSE 'Sugestão de leitura · Mínima' END,
       a.id::text,NULL,
       CASE WHEN recurso='serie_cq' THEN 'controle_qualidade' ELSE 'manutencao_temperaturas' END
FROM labs.assistencia_evento a JOIN admin.vinculo v ON v.id=a.vinculo_id AND v.organizacao_id=a.organizacao_id
JOIN admin.pessoa p ON p.id=v.pessoa_id;

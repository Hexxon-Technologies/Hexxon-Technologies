-- A origem V026 permanece imutável e não é concedida à aplicação.
CREATE VIEW labs.cq_fila AS
SELECT organizacao_id, unidade_id, origem_id, motivo, corte,
       original->>'exam_name' AS exame, original->>'area' AS area,
       original->>'level' AS nivel, original->>'lot_number' AS lote,
       original->>'equipment' AS equipamento, original->>'status' AS situacao_original,
       (original->>'date')::date AS data, (original->>'value')::numeric AS valor,
       (original->>'target_value')::numeric AS alvo, (original->>'target_sd')::numeric AS dp,
       (original->>'cv_limit')::numeric AS limite
FROM labs.cq_pendencia_labbio;

CREATE TABLE labs.cq_decisao (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    justificativa text NOT NULL CHECK (length(btrim(justificativa)) BETWEEN 1 AND 240),
    acao text NOT NULL CHECK (acao IN ('incorporar','arquivar')),
    leitura_id uuid UNIQUE,
    revisao integer NOT NULL DEFAULT 1 CHECK (revisao=1),
    PRIMARY KEY(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(organizacao_id,unidade_id,origem_id)
      REFERENCES labs.cq_pendencia_labbio(organizacao_id,unidade_id,origem_id),
    FOREIGN KEY(leitura_id,revisao) REFERENCES labs.cq_leitura(id,revisao),
    CHECK ((acao='incorporar')=(leitura_id IS NOT NULL))
);

-- Projeção somente de metadados. A busca filtra organização, módulo e unidade antes de paginar.
CREATE VIEW labs.auditoria AS
WITH operacoes(org,unidade,instante,vinculo,fonte,acao,objeto,revisao,modulo) AS (
    SELECT r.organizacao_id,r.unidade_id,m.instante,m.vinculo_id,r.rotina,m.acao,r.id,m.revisao,
           CASE r.rotina WHEN 'reagentes' THEN 'estoque_reagentes' WHEN 'equipamentos'
             THEN 'manutencao_temperaturas' ELSE 'controle_qualidade' END
    FROM labs.movimento m JOIN labs.registro r ON r.id=m.registro_id
    UNION ALL
    SELECT organizacao_id,unidade_id,instante,vinculo_id,'temperatura',acao,medicao_id,revisao,'manutencao_temperaturas'
    FROM labs.temperatura_evento
    UNION ALL
    SELECT r.organizacao_id,r.unidade_id,l.instante,l.vinculo_id,'medicoes',
           CASE WHEN l.anulada THEN 'anular' WHEN l.revisao=1 THEN 'registrar'
                WHEN l.pos_valor IS NOT NULL THEN 'pós-calibração' ELSE 'revisar' END,
           l.id,l.revisao,'controle_qualidade'
    FROM labs.cq_leitura l JOIN labs.cq_referencia r ON r.id=l.referencia
    UNION ALL
    SELECT organizacao_id,unidade_id,criada_em,vinculo_id,'referencias','criar',id,1,'controle_qualidade'
    FROM labs.cq_referencia
    UNION ALL
    SELECT organizacao_id,unidade_id,criado_em,vinculo_id,'sedimento','registrar',id,1,'controle_qualidade'
    FROM labs.cq_sedimento
    UNION ALL
    SELECT DISTINCT organizacao_id,unidade_id,criado_em,vinculo_id,'hematologia','registrar',ficha,1,'controle_qualidade'
    FROM labs.cq_comparativo
    UNION ALL
    SELECT r.organizacao_id,r.unidade_id,i.instante,i.vinculo_id,'importacoes',
           CASE WHEN i.erro IS NULL THEN 'importar' ELSE 'importação recusada' END,i.id,1,'controle_qualidade'
    FROM labs.cq_importacao i JOIN labs.cq_referencia r ON r.id=i.referencia
    UNION ALL
    SELECT organizacao_id,unidade_id,corte,importado_por,'pendencias','aguardando revisão',origem_id,0,'controle_qualidade'
    FROM labs.cq_pendencia_labbio
    UNION ALL
    SELECT organizacao_id,unidade_id,instante,vinculo_id,'pendencias',acao,origem_id,1,'controle_qualidade'
    FROM labs.cq_decisao
    UNION ALL
    SELECT organizacao_id,unidade_id,criado_em,vinculo_id,'documentos','emitir',id,0,'controle_qualidade'
    FROM labs.cq_relatorio
    UNION ALL
    SELECT r.organizacao_id,r.unidade_id,e.criado_em,e.vinculo_id,'documentos',e.acao,e.relatorio,e.revisao,'controle_qualidade'
    FROM labs.cq_evento e JOIN labs.cq_relatorio r ON r.id=e.relatorio
    UNION ALL
    SELECT r.organizacao_id,r.unidade_id,e.criado_em,e.vinculo_id,'relatorios',e.acao,e.relatorio_id,e.revisao,
           CASE r.modelo WHEN 'westgard_pos' THEN 'controle_qualidade'
             WHEN 'reagentes_rastreabilidade' THEN 'estoque_reagentes'
             WHEN 'manutencao_indicadores' THEN 'manutencao_temperaturas'
             WHEN 'temperatura_consolidado' THEN 'manutencao_temperaturas' ELSE 'geral' END
    FROM labs.relatorio_v2_evento e JOIN labs.relatorio_v2 r ON r.id=e.relatorio_id
)
SELECT org AS organizacao_id,unidade AS unidade_id,instante,p.identidade AS autor,
       fonte,acao,objeto::text AS objeto,revisao,modulo
FROM operacoes o JOIN admin.vinculo v ON v.id=o.vinculo AND v.organizacao_id=o.org
JOIN admin.pessoa p ON p.id=v.pessoa_id
UNION ALL
SELECT organizacao_id,NULL,instante,autor,'organizacao',acao,id::text,NULL,'organizacao' FROM admin.evento
UNION ALL
SELECT organizacao_id,unidade_id,instante,coalesce(autor,'LabBio'),'estoque_legado',
       coalesce(acao,'movimentação'),origem_id::text,NULL,'estoque_reagentes'
FROM labs.historico_estoque WHERE instante IS NOT NULL;

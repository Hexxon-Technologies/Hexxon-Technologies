-- Carga idempotente de Controle de Qualidade (Bioquímica e Coagulação) em pg_temp.
SET LOCAL search_path=pg_catalog,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='60s';
LOCK TABLE labs.cq_exame_labbio, labs.cq_referencia_labbio, labs.cq_leitura_labbio, labs.cq_pendencia_labbio
    IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT FROM destino d JOIN admin.organizacao o ON o.id=d.org AND o.endereco=d.endereco
    JOIN admin.unidade u ON u.organizacao_id=o.id AND u.id=d.unidade AND u.ativa
    JOIN admin.vinculo v ON v.organizacao_id=o.id AND v.id=d.autor AND v.ativo AND v.papel='administrador'
      AND (v.unidade_id IS NULL OR v.unidade_id=u.id)
    JOIN admin.assinatura a ON a.organizacao_id=o.id AND a.situacao='vigente'
    JOIN admin.implantacao i ON i.assinatura_id=a.id AND i.produto='labs' AND i.situacao='ativa'
    JOIN admin.modulo_organizacao m ON m.assinatura_id=a.id AND m.produto='labs'
      AND m.modulo='controle_qualidade' AND m.habilitado
    FOR SHARE OF o,u,v,a,i,m
  ) THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
END $$;

CREATE TEMP TABLE entrada_exames ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'exames') obj;
ALTER TABLE entrada_exames ADD PRIMARY KEY (id);

CREATE TEMP TABLE entrada_refs ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,
       NULLIF(obj->>'exam_id','')::uuid AS exam_id,
       obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'referencias') obj;
ALTER TABLE entrada_refs ADD PRIMARY KEY (id);

CREATE TEMP TABLE entrada_leituras ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,
       NULLIF(obj->>'reference_id','')::uuid AS reference_id,
       obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'leituras') obj;
ALTER TABLE entrada_leituras ADD PRIMARY KEY (id);

CREATE TEMP TABLE entrada_violacoes ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,
       NULLIF(obj->>'qc_record_id','')::uuid AS qc_record_id,
       obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'violacoes') obj;
ALTER TABLE entrada_violacoes ADD PRIMARY KEY (id);

CREATE TEMP TABLE entrada_pos ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,
       NULLIF(obj->>'qc_record_id','')::uuid AS qc_record_id,
       obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'pos_calibracoes') obj;
ALTER TABLE entrada_pos ADD PRIMARY KEY (id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM entrada_refs) AND NOT EXISTS (SELECT FROM entrada_leituras) THEN
    RAISE EXCEPTION 'HX_VAZIO';
  END IF;
  IF EXISTS (SELECT FROM labs.cq_exame_labbio l JOIN entrada_exames e ON e.id=l.origem_id
             CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_referencia_labbio l JOIN entrada_refs e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_leitura_labbio l JOIN entrada_leituras e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_pendencia_labbio l JOIN entrada_leituras e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
    THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;

  IF EXISTS (SELECT FROM labs.cq_referencia_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_pendencia_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) THEN
    IF EXISTS (
      SELECT FROM (
        SELECT e.id, e.original FROM entrada_exames e
        WHERE lower(translate(coalesce(e.original->>'area',''), 'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇ', 'áàãâäéèêëíìîïóòôõöúùûüç')) NOT LIKE 'coag%'
      ) e FULL JOIN (SELECT l.* FROM labs.cq_exame_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM entrada_refs e FULL JOIN (SELECT l.* FROM labs.cq_referencia_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM (
        SELECT l.id, l.original FROM entrada_leituras l
        WHERE l.reference_id IS NOT NULL AND (l.original->>'value') IS NOT NULL AND (l.original->>'date') IS NOT NULL
          AND EXISTS (SELECT FROM entrada_refs r WHERE r.id=l.reference_id)
      ) e FULL JOIN (SELECT l.* FROM labs.cq_leitura_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM (
        SELECT l.id, l.original FROM entrada_leituras l
        WHERE l.reference_id IS NULL OR (l.original->>'value') IS NULL OR (l.original->>'date') IS NULL
          OR NOT EXISTS (SELECT FROM entrada_refs r WHERE r.id=l.reference_id)
      ) e FULL JOIN (SELECT l.* FROM labs.cq_pendencia_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) THEN RAISE EXCEPTION 'HX_CORTE_ALTERADO'; END IF;
  END IF;
END $$;

-- 1. Catálogo de exames de Bioquímica (labs.cq_exame)
CREATE TEMP TABLE novos_exames ON COMMIT DROP AS
SELECT e.id AS origem_id,
       gen_random_uuid() AS exame_id,
       left(coalesce(nullif(btrim(e.original->>'name'),''), 'Exame LabBio'), 120) AS nome,
       left(coalesce(nullif(btrim(e.original->>'unit'),''), 'mg/dL'), 40) AS medida,
       coalesce((e.original->>'is_active')::boolean, true) AS ativo,
       coalesce((e.original->>'updated_at')::timestamptz, (e.original->>'created_at')::timestamptz, d.corte) AS atualizado_em,
       CASE WHEN lower(translate(coalesce(e.original->>'area',''), 'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇ', 'áàãâäéèêëíìîïóòôõöúùûüç')) LIKE 'coag%'
            THEN 'coagulacao' ELSE 'bioquimica' END AS area,
       e.original, d.org, d.unidade, d.autor, d.corte
FROM entrada_exames e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.cq_exame_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

-- Insere exames de Bioquímica no catálogo (sem duplicar caso já exista mesma chave+medida)
INSERT INTO labs.cq_exame(id,organizacao_id,unidade_id,nome,medida,ativo,vinculo_id,atualizado_em)
SELECT DISTINCT ON (org, unidade, labs.cq_chave(nome), medida)
       exame_id, org, unidade, nome, medida, ativo, autor, atualizado_em
FROM novos_exames
WHERE area = 'bioquimica'
ORDER BY org, unidade, labs.cq_chave(nome), medida, origem_id
ON CONFLICT (organizacao_id, unidade_id, chave, medida) DO NOTHING;

INSERT INTO labs.cq_exame_labbio(organizacao_id,unidade_id,origem_id,exame_id,corte,importado_por,original)
SELECT n.org, n.unidade, n.origem_id, c.id, n.corte, n.autor, n.original
FROM novos_exames n
JOIN labs.cq_exame c
  ON c.organizacao_id=n.org AND c.unidade_id=n.unidade
 AND c.chave=labs.cq_chave(n.nome) AND c.medida=n.medida
WHERE n.area = 'bioquimica'
  AND NOT EXISTS (SELECT FROM labs.cq_exame_labbio x WHERE x.exame_id=c.id);

-- 2. Referências (Bioquímica e Coagulação)
CREATE TEMP TABLE ref_meta ON COMMIT DROP AS
SELECT r.id AS origem_id,
       r.exam_id,
       r.original,
       CASE
         WHEN lower(translate(coalesce(ex.original->>'area', rec.area_amostra, 'bioquimica'),
              'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇ', 'áàãâäéèêëíìîïóòôõöúùûüç')) LIKE 'coag%'
         THEN 'coagulacao' ELSE 'bioquimica'
       END AS area,
       left(coalesce(nullif(btrim(r.original->>'name'),''), nullif(btrim(ex.original->>'name'),''),
                     nullif(btrim(rec.nome_amostra),''), 'Exame LabBio'), 120) AS nome,
       left(coalesce(nullif(btrim(r.original->>'lot_number'),''), 'SEM-LOTE'), 80) AS lote_base,
       left(coalesce(nullif(btrim(r.original->>'level'),''), 'Nível 1'), 60) AS nivel,
       left(coalesce(nullif(btrim(rec.equipamento),''), 'LabBio'), 80) AS equipamento,
       left(coalesce(nullif(btrim(ex.original->>'unit'),''),
                     CASE WHEN lower(translate(coalesce(ex.original->>'area', rec.area_amostra, ''),
                               'ÁÀÃÂÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇ', 'áàãâäéèêëíìîïóòôõöúùûüç')) LIKE 'coag%'
                          THEN 's' ELSE 'mg/dL' END), 40) AS medida,
       coalesce((r.original->>'target_value')::numeric, 0) AS alvo,
       coalesce(NULLIF((r.original->>'target_sd')::numeric, 0), 1) AS dp,
       CASE WHEN (r.original->>'cv_max_threshold')::numeric >= 0
            THEN (r.original->>'cv_max_threshold')::numeric END AS limite,
       left(coalesce(btrim(r.original->>'manufacturer'),''), 120) AS fabricante,
       least(
         coalesce((r.original->>'valid_from')::date, rec.min_data, (r.original->>'created_at')::date, CURRENT_DATE),
         coalesce(rec.min_data, (r.original->>'valid_from')::date, (r.original->>'created_at')::date, CURRENT_DATE)
       ) AS inicio,
       greatest(
         coalesce((r.original->>'valid_from')::date, rec.min_data, (r.original->>'created_at')::date, CURRENT_DATE),
         coalesce((r.original->>'valid_until')::date,
                  coalesce((r.original->>'valid_from')::date, rec.min_data, CURRENT_DATE) + 365),
         coalesce(rec.max_data, (r.original->>'valid_from')::date, CURRENT_DATE)
       ) AS fim,
       coalesce((r.original->>'created_at')::timestamptz, d.corte) AS criada_em,
       d.org, d.unidade, d.autor, d.corte
FROM entrada_refs r
CROSS JOIN destino d
LEFT JOIN entrada_exames ex ON ex.id = r.exam_id
LEFT JOIN LATERAL (
    SELECT min((l.original->>'date')::date) AS min_data,
           max((l.original->>'date')::date) AS max_data,
           max(nullif(btrim(l.original->>'area'),'')) AS area_amostra,
           max(nullif(btrim(l.original->>'exam_name'),'')) AS nome_amostra,
           max(nullif(btrim(l.original->>'equipment'),'')) AS equipamento
    FROM entrada_leituras l WHERE l.reference_id = r.id
) rec ON true
WHERE NOT EXISTS (SELECT FROM labs.cq_referencia_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,r.id));

-- Garante exame de catálogo para qualquer referência de Bioquímica sem exam_id prévio
INSERT INTO labs.cq_exame(organizacao_id,unidade_id,nome,medida,ativo,vinculo_id,atualizado_em)
SELECT DISTINCT ON (org, unidade, labs.cq_chave(nome), medida)
       org, unidade, nome, medida, true, autor, criada_em
FROM ref_meta
WHERE area = 'bioquimica'
ORDER BY org, unidade, labs.cq_chave(nome), medida, origem_id
ON CONFLICT (organizacao_id, unidade_id, chave, medida) DO NOTHING;

CREATE TEMP TABLE novas_refs ON COMMIT DROP AS
SELECT m.*,
       gen_random_uuid() AS referencia_id,
       CASE WHEN m.area = 'bioquimica' THEN coalesce(exl.exame_id, exc.id) END AS exame_resolvido,
       CASE WHEN row_number() OVER (
              PARTITION BY m.unidade, m.area, lower(m.nome), lower(m.lote_base), lower(m.nivel), lower(m.equipamento), m.inicio
              ORDER BY m.criada_em, m.origem_id
            ) = 1 THEN m.lote_base
            ELSE m.lote_base || ' #' || row_number() OVER (
              PARTITION BY m.unidade, m.area, lower(m.nome), lower(m.lote_base), lower(m.nivel), lower(m.equipamento), m.inicio
              ORDER BY m.criada_em, m.origem_id
            ) END AS lote
FROM ref_meta m
LEFT JOIN labs.cq_exame_labbio exl
  ON (exl.organizacao_id, exl.unidade_id, exl.origem_id) = (m.org, m.unidade, m.exam_id)
LEFT JOIN labs.cq_exame exc
  ON m.area = 'bioquimica' AND exc.organizacao_id = m.org AND exc.unidade_id = m.unidade
 AND exc.chave = labs.cq_chave(m.nome) AND exc.medida = m.medida;

INSERT INTO labs.cq_referencia(id,organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,
    modo,alvo,dp,limite,fabricante,inicio,fim,exame_id,vinculo_id,criada_em)
SELECT referencia_id, org, unidade, area, nome, lote, nivel, equipamento, medida,
       'desvio', alvo, dp, limite, fabricante, inicio, fim, exame_resolvido, autor, criada_em
FROM novas_refs;

INSERT INTO labs.cq_referencia_labbio(organizacao_id,unidade_id,origem_id,referencia_id,corte,importado_por,original)
SELECT org, unidade, origem_id, referencia_id, corte, autor, original FROM novas_refs;

-- 3. Pendências (medições sem referência válida, sem valor ou sem data)
CREATE TEMP TABLE novas_pendencias ON COMMIT DROP AS
SELECT l.id AS origem_id,
       CASE
         WHEN l.reference_id IS NULL THEN 'SEM_REFERENCIA'
         WHEN NOT EXISTS (SELECT FROM labs.cq_referencia_labbio r
                          WHERE (r.organizacao_id,r.unidade_id,r.origem_id)=(d.org,d.unidade,l.reference_id))
           THEN 'REFERENCIA_AUSENTE'
         WHEN (l.original->>'value') IS NULL THEN 'VALOR_AUSENTE'
         ELSE 'DATA_AUSENTE'
       END AS motivo,
       l.original, d.org, d.unidade, d.autor, d.corte
FROM entrada_leituras l CROSS JOIN destino d
WHERE (l.reference_id IS NULL OR (l.original->>'value') IS NULL OR (l.original->>'date') IS NULL
       OR NOT EXISTS (SELECT FROM labs.cq_referencia_labbio r
                      WHERE (r.organizacao_id,r.unidade_id,r.origem_id)=(d.org,d.unidade,l.reference_id)))
  AND NOT EXISTS (SELECT FROM labs.cq_pendencia_labbio p
                  WHERE (p.organizacao_id,p.unidade_id,p.origem_id)=(d.org,d.unidade,l.id));

INSERT INTO labs.cq_pendencia_labbio(organizacao_id,unidade_id,origem_id,motivo,corte,importado_por,original)
SELECT org, unidade, origem_id, motivo, corte, autor, original FROM novas_pendencias;

-- 4. Leituras válidas com grupos repetidos determinísticos, pós-calibração e sinais Westgard
CREATE TEMP TABLE violacoes_agg ON COMMIT DROP AS
SELECT qc_record_id,
       string_agg(DISTINCT
         CASE
           WHEN lower(regexp_replace(btrim(original->>'rule'), '[_:]', '-', 'g')) = 'r-4s' THEN 'R-4s'
           ELSE lower(regexp_replace(btrim(original->>'rule'), '[_:]', '-', 'g'))
         END, ',' ORDER BY
         CASE
           WHEN lower(regexp_replace(btrim(original->>'rule'), '[_:]', '-', 'g')) = 'r-4s' THEN 'R-4s'
           ELSE lower(regexp_replace(btrim(original->>'rule'), '[_:]', '-', 'g'))
         END
       ) AS sinais
FROM entrada_violacoes
WHERE qc_record_id IS NOT NULL AND nullif(btrim(original->>'rule'),'') IS NOT NULL
GROUP BY qc_record_id;

CREATE TEMP TABLE pos_ultima ON COMMIT DROP AS
SELECT DISTINCT ON (qc_record_id)
       qc_record_id,
       (original->>'date')::date AS pos_data,
       (original->>'post_calibration_value')::numeric AS pos_valor,
       nullif(btrim(original->>'analyst'),'') AS pos_analista,
       nullif(btrim(original->>'notes'),'') AS pos_nota
FROM entrada_pos
WHERE qc_record_id IS NOT NULL AND (original->>'post_calibration_value') IS NOT NULL
ORDER BY qc_record_id, (original->>'date')::date DESC NULLS LAST, (original->>'created_at')::timestamptz DESC NULLS LAST, id DESC;

CREATE TEMP TABLE novas_leituras ON COMMIT DROP AS
SELECT l.id AS origem_id,
       gen_random_uuid() AS leitura_id,
       rl.referencia_id,
       (l.original->>'date')::date AS data,
       'LABBIO-' || row_number() OVER (
         PARTITION BY rl.referencia_id, (l.original->>'date')::date
         ORDER BY (l.original->>'created_at')::timestamptz NULLS LAST, l.id
       ) AS rodada,
       (l.original->>'value')::numeric AS valor,
       left(concat_ws(' · ',
         'Importado do LabBio',
         CASE WHEN nullif(btrim(l.original->>'analyst'),'') IS NOT NULL
              THEN 'Analista: ' || btrim(l.original->>'analyst') END,
         CASE WHEN nullif(btrim(l.original->>'equipment'),'') IS NOT NULL
              THEN 'Equip.: ' || btrim(l.original->>'equipment') END,
         CASE WHEN pc.pos_nota IS NOT NULL THEN 'Pós-cal.: ' || pc.pos_nota END
       ), 500) AS nota,
       CASE WHEN pc.pos_valor IS NOT NULL
            THEN greatest(coalesce(pc.pos_data, (l.original->>'date')::date), (l.original->>'date')::date) END AS pos_data,
       pc.pos_valor,
       coalesce(v.sinais, '') AS sinais_gravados,
       coalesce((l.original->>'created_at')::timestamptz, d.corte) AS instante,
       l.original, d.org, d.unidade, d.autor, d.corte
FROM entrada_leituras l
CROSS JOIN destino d
JOIN labs.cq_referencia_labbio rl
  ON (rl.organizacao_id, rl.unidade_id, rl.origem_id) = (d.org, d.unidade, l.reference_id)
LEFT JOIN violacoes_agg v ON v.qc_record_id = l.id
LEFT JOIN pos_ultima pc ON pc.qc_record_id = l.id
WHERE (l.original->>'value') IS NOT NULL AND (l.original->>'date') IS NOT NULL
  AND NOT EXISTS (SELECT FROM labs.cq_leitura_labbio x
                  WHERE (x.organizacao_id,x.unidade_id,x.origem_id)=(d.org,d.unidade,l.id));

INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,
    pos_data,pos_valor,sinais_gravados,vinculo_id,instante,anulada,cv_limite)
SELECT leitura_id, 1, referencia_id, data, rodada, valor, NULL, nota, '',
       pos_data, pos_valor, sinais_gravados, autor, instante, false,
       CASE WHEN (original->>'cv_limit') ~ '^[0-9]{1,10}([.][0-9]{1,8})?$'
              AND EXISTS(SELECT FROM labs.cq_referencia r WHERE r.id=novas_leituras.referencia_id AND r.area='bioquimica')
            THEN (original->>'cv_limit')::numeric END
FROM novas_leituras;

INSERT INTO labs.cq_leitura_labbio(organizacao_id,unidade_id,origem_id,leitura_id,corte,importado_por,original)
SELECT org, unidade, origem_id, leitura_id, corte, autor, original FROM novas_leituras;

SELECT jsonb_build_object(
    'novos_exames', (SELECT count(*) FROM novos_exames WHERE area = 'bioquimica'),
    'novas_referencias', (SELECT count(*) FROM novas_refs),
    'novas_leituras', (SELECT count(*) FROM novas_leituras),
    'novas_pendencias', (SELECT count(*) FROM novas_pendencias),
    'pos_calibracoes_vinculadas', (SELECT count(*) FROM novas_leituras WHERE pos_valor IS NOT NULL),
    'leituras_com_sinais', (SELECT count(*) FROM novas_leituras WHERE sinais_gravados <> '')
);

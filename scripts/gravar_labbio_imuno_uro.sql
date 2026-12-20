-- Carga idempotente de Imunologia (rodadas qualitativas + legado) e Uroanálise (tira + sedimento) em pg_temp.
SET LOCAL search_path=pg_catalog,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='60s';
LOCK TABLE labs.cq_imuno_conjunto_labbio, labs.cq_imuno_item_labbio, labs.cq_imuno_resultado_labbio,
           labs.cq_uro_tira_labbio, labs.cq_uro_sedimento_labbio IN SHARE ROW EXCLUSIVE MODE;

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

CREATE TEMP TABLE e_imuno_conj ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'imuno_conjuntos') obj;
ALTER TABLE e_imuno_conj ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_imuno_itens ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, (obj->>'control_set_id')::uuid AS set_id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'imuno_itens') obj;
ALTER TABLE e_imuno_itens ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_imuno_rodadas ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, (obj->>'control_set_id')::uuid AS set_id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'imuno_rodadas') obj;
ALTER TABLE e_imuno_rodadas ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_imuno_res ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, (obj->>'run_id')::uuid AS run_id,
       NULLIF(obj->>'control_item_id','')::uuid AS item_id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'imuno_resultados') obj;
ALTER TABLE e_imuno_res ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_imuno_leg ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'imuno_legado') obj;
ALTER TABLE e_imuno_leg ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_uro_conj ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'uro_conjuntos') obj;
ALTER TABLE e_uro_conj ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_uro_tiras ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, (obj->>'control_set_id')::uuid AS set_id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'uro_tiras') obj;
ALTER TABLE e_uro_tiras ADD PRIMARY KEY (id);

CREATE TEMP TABLE e_uro_sed ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'uro_sedimentos') obj;
ALTER TABLE e_uro_sed ADD PRIMARY KEY (id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM e_imuno_conj) AND NOT EXISTS (SELECT FROM e_imuno_leg)
     AND NOT EXISTS (SELECT FROM e_uro_conj) AND NOT EXISTS (SELECT FROM e_uro_sed) THEN
    RAISE EXCEPTION 'HX_VAZIO';
  END IF;
  IF EXISTS (SELECT FROM labs.cq_imuno_conjunto_labbio l JOIN e_imuno_conj e ON e.id=l.origem_id
             CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_imuno_resultado_labbio l JOIN e_imuno_res e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_imuno_resultado_labbio l JOIN e_imuno_leg e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_uro_tira_labbio l JOIN e_uro_conj e ON e.id=l.origem_id AND l.tipo='conjunto'
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_uro_sedimento_labbio l JOIN e_uro_sed e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
    THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;

  IF EXISTS (SELECT FROM labs.cq_imuno_conjunto_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_imuno_resultado_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_uro_tira_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.cq_uro_sedimento_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) THEN
    IF EXISTS (
      SELECT FROM e_imuno_conj e FULL JOIN (SELECT l.* FROM labs.cq_imuno_conjunto_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM e_imuno_res e FULL JOIN (SELECT l.* FROM labs.cq_imuno_resultado_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade) WHERE l.formato='rodada') a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM e_imuno_leg e FULL JOIN (SELECT l.* FROM labs.cq_imuno_resultado_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade) WHERE l.formato='legado') a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM e_uro_tiras e FULL JOIN (SELECT l.* FROM labs.cq_uro_tira_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade) WHERE l.tipo='rodada') a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM e_uro_sed e FULL JOIN (SELECT l.* FROM labs.cq_uro_sedimento_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) THEN RAISE EXCEPTION 'HX_CORTE_ALTERADO'; END IF;
  END IF;
END $$;

-- 1. Imunologia · Conjuntos e Itens qualitativos
CREATE TEMP TABLE novos_imuno_conj ON COMMIT DROP AS
SELECT e.id AS origem_id, gen_random_uuid() AS conjunto_id, e.original, d.org, d.unidade, d.autor, d.corte
FROM e_imuno_conj e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.cq_imuno_conjunto_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

INSERT INTO labs.cq_imuno_conjunto_labbio(organizacao_id,unidade_id,origem_id,conjunto_id,corte,importado_por,original)
SELECT org, unidade, origem_id, conjunto_id, corte, autor, original FROM novos_imuno_conj;

CREATE TEMP TABLE novos_imuno_itens ON COMMIT DROP AS
SELECT i.id AS origem_id,
       gen_random_uuid() AS referencia_id,
       cl.conjunto_id,
       row_number() OVER (PARTITION BY cl.conjunto_id ORDER BY coalesce((i.original->>'display_order')::int, 1), i.id) AS ordem,
       left(coalesce(nullif(btrim(c.original->>'analito'),''),'Imunologia') || ' · '
            || coalesce(nullif(btrim(i.original->>'name'),''),'Controle'), 120) AS nome,
       left(coalesce(nullif(btrim(c.original->>'lot_number'),''),'SEM-LOTE'), 80) AS lote,
       left(coalesce(nullif(btrim(i.original->>'name'),''),'Controle'), 60) AS nivel,
       left(coalesce(btrim(c.original->>'manufacturer'),''), 120) AS fabricante,
       left(coalesce(nullif(btrim(i.original->>'expected_result'),''),'REAGENTE'), 60) AS esperado,
       least(
         coalesce((c.original->>'created_at')::date, CURRENT_DATE),
         coalesce((c.original->>'valid_until')::date, CURRENT_DATE),
         coalesce(rod.min_data, (c.original->>'created_at')::date, CURRENT_DATE)
       ) AS inicio,
       greatest(
         coalesce((c.original->>'valid_until')::date, CURRENT_DATE),
         coalesce((c.original->>'created_at')::date, CURRENT_DATE),
         coalesce(rod.max_data, (c.original->>'valid_until')::date, CURRENT_DATE)
       ) AS fim,
       coalesce((c.original->>'created_at')::timestamptz, d.corte) AS criada_em,
       i.original, d.org, d.unidade, d.autor, d.corte
FROM e_imuno_itens i
CROSS JOIN destino d
JOIN e_imuno_conj c ON c.id = i.set_id
JOIN labs.cq_imuno_conjunto_labbio cl ON (cl.organizacao_id,cl.unidade_id,cl.origem_id)=(d.org,d.unidade,c.id)
LEFT JOIN LATERAL (
    SELECT min((r.original->>'data_medicao')::date) AS min_data,
           max((r.original->>'data_medicao')::date) AS max_data
    FROM e_imuno_rodadas r WHERE r.set_id = c.id
) rod ON true
WHERE NOT EXISTS (SELECT FROM labs.cq_imuno_item_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,i.id));

INSERT INTO labs.cq_referencia(id,organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,
    modo,esperado,fabricante,inicio,fim,conjunto,ordem,vinculo_id,criada_em)
SELECT referencia_id, org, unidade, 'imunologia', nome, lote, nivel, 'Imunologia', 'Qualitativo',
       'texto', esperado, fabricante, inicio, fim, conjunto_id, ordem, autor, criada_em
FROM novos_imuno_itens;

INSERT INTO labs.cq_imuno_item_labbio(organizacao_id,unidade_id,origem_id,referencia_id,corte,importado_por,original)
SELECT org, unidade, origem_id, referencia_id, corte, autor, original FROM novos_imuno_itens;

-- 2. Imunologia · Resultados de rodadas qualitativas
CREATE TEMP TABLE novos_imuno_res ON COMMIT DROP AS
SELECT res.id AS origem_id,
       gen_random_uuid() AS leitura_id,
       il.referencia_id,
       (run.original->>'data_medicao')::date AS data,
       'LABBIO-IMUNO-' || row_number() OVER (
         PARTITION BY il.referencia_id, (run.original->>'data_medicao')::date
         ORDER BY (run.original->>'created_at')::timestamptz NULLS LAST, res.id
       ) AS rodada,
       left(coalesce(nullif(btrim(res.original->>'observed_result'),''),'NÃO INFORMADO'), 80) AS observado,
       run.id AS grupo,
       CASE WHEN upper(coalesce(res.original->>'status','')) IN ('CONFORME','APROVADO','OK') THEN ''
            ELSE 'Divergência' END AS sinais_gravados,
       left(concat_ws(' · ',
         'Importado do LabBio (Imunologia)',
         CASE WHEN nullif(btrim(run.original->>'analyst'),'') IS NOT NULL
              THEN 'Analista: ' || btrim(run.original->>'analyst') END,
         nullif(btrim(run.original->>'notes'),'')
       ), 500) AS nota,
       coalesce((run.original->>'created_at')::timestamptz, d.corte) AS instante,
       res.original, d.org, d.unidade, d.autor, d.corte
FROM e_imuno_res res
CROSS JOIN destino d
JOIN e_imuno_rodadas run ON run.id = res.run_id
JOIN labs.cq_imuno_item_labbio il
  ON (il.organizacao_id,il.unidade_id,il.origem_id)=(d.org,d.unidade,res.item_id)
WHERE NOT EXISTS (SELECT FROM labs.cq_imuno_resultado_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,res.id));

INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,
    grupo,sinais_gravados,vinculo_id,instante,anulada)
SELECT leitura_id, 1, referencia_id, data, rodada, NULL, observado, nota, '',
       grupo, sinais_gravados, autor, instante, false
FROM novos_imuno_res;

INSERT INTO labs.cq_imuno_resultado_labbio(organizacao_id,unidade_id,origem_id,leitura_id,formato,corte,importado_por,original)
SELECT org, unidade, origem_id, leitura_id, 'rodada', corte, autor, original FROM novos_imuno_res;

-- 3. Imunologia · Medições legadas (formato qc_records)
CREATE TEMP TABLE novos_imuno_leg ON COMMIT DROP AS
SELECT e.id AS origem_id,
       gen_random_uuid() AS leitura_id,
       left(coalesce(nullif(btrim(e.original->>'exam_name'),''),'Imunologia Legado'), 120) AS nome,
       left(coalesce(nullif(btrim(e.original->>'lot_number'),''),'LEGADO'), 80) AS lote,
       left(coalesce(nullif(btrim(e.original->>'level'),''),'Nível 1'), 60) AS nivel,
       left(coalesce(nullif(btrim(e.original->>'equipment'),''),'LabBio'), 80) AS equipamento,
       (e.original->>'date')::date AS data,
       (e.original->>'value')::numeric AS valor,
       coalesce((e.original->>'target_value')::numeric, (e.original->>'value')::numeric, 0) AS alvo,
       coalesce(NULLIF((e.original->>'target_sd')::numeric, 0), 1) AS dp,
       CASE WHEN (e.original->>'cv_limit')::numeric >= 0 THEN (e.original->>'cv_limit')::numeric END AS limite,
       left(concat_ws(' · ',
         'Importado do LabBio (Imunologia legado)',
         CASE WHEN nullif(btrim(e.original->>'analyst'),'') IS NOT NULL
              THEN 'Analista: ' || btrim(e.original->>'analyst') END
       ), 500) AS nota,
       coalesce((e.original->>'created_at')::timestamptz, d.corte) AS instante,
       e.original, d.org, d.unidade, d.autor, d.corte
FROM e_imuno_leg e CROSS JOIN destino d
WHERE (e.original->>'value') IS NOT NULL AND (e.original->>'date') IS NOT NULL
  AND NOT EXISTS (SELECT FROM labs.cq_imuno_resultado_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

-- Cria uma referência legada por série única de Imunologia legado (se ainda não existir)
INSERT INTO labs.cq_referencia(organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,
    modo,alvo,dp,limite,fabricante,inicio,fim,vinculo_id,criada_em)
SELECT org, unidade, 'imunologia', nome, lote, nivel, equipamento, 'Índice',
       'desvio', max(alvo), max(dp), max(limite), '', min(data), max(data), autor, min(instante)
FROM novos_imuno_leg
GROUP BY org, unidade, nome, lote, nivel, equipamento, autor
ON CONFLICT (unidade_id, area, lower(nome), lower(lote), lower(nivel), lower(equipamento), inicio) DO NOTHING;

CREATE TEMP TABLE leituras_imuno_leg_map ON COMMIT DROP AS
SELECT n.*,
       r.id AS referencia_id,
       'LABBIO-LEG-' || row_number() OVER (PARTITION BY r.id, n.data ORDER BY n.instante, n.origem_id) AS rodada
FROM novos_imuno_leg n
JOIN LATERAL (
    SELECT r.id FROM labs.cq_referencia r
    WHERE r.organizacao_id=n.org AND r.unidade_id=n.unidade AND r.area='imunologia'
      AND lower(r.nome)=lower(n.nome) AND lower(r.lote)=lower(n.lote)
      AND lower(r.nivel)=lower(n.nivel) AND lower(r.equipamento)=lower(n.equipamento)
      AND n.data BETWEEN r.inicio AND r.fim
    ORDER BY r.criada_em LIMIT 1
) r ON true;

INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,
    sinais_gravados,vinculo_id,instante,anulada)
SELECT leitura_id, 1, referencia_id, data, rodada, valor, NULL, nota, '',
       '', autor, instante, false
FROM leituras_imuno_leg_map;

INSERT INTO labs.cq_imuno_resultado_labbio(organizacao_id,unidade_id,origem_id,leitura_id,formato,corte,importado_por,original)
SELECT org, unidade, origem_id, leitura_id, 'legado', corte, autor, original FROM leituras_imuno_leg_map;

-- 4. Uroanálise · Conjuntos e Rodadas de Tira Reativa
CREATE TEMP TABLE novos_uro_conj ON COMMIT DROP AS
SELECT e.id AS origem_id, gen_random_uuid() AS conjunto_id, e.original, d.org, d.unidade, d.autor, d.corte
FROM e_uro_conj e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.cq_uro_tira_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.tipo,l.origem_id)=(d.org,d.unidade,'conjunto',e.id));

INSERT INTO labs.cq_uro_tira_labbio(organizacao_id,unidade_id,tipo,origem_id,destino_id,corte,importado_por,original)
SELECT org, unidade, 'conjunto', origem_id, conjunto_id, corte, autor, original FROM novos_uro_conj;

-- Cria os 8 parâmetros da tira para cada conjunto novo
INSERT INTO labs.cq_referencia(organizacao_id,unidade_id,area,nome,lote,nivel,equipamento,medida,
    modo,minimo,maximo,esperado,fabricante,inicio,fim,conjunto,ordem,vinculo_id,criada_em)
SELECT c.org, c.unidade, 'uroanalise', p.nome,
       left(coalesce(nullif(btrim(c.original->>'control_lot_number'),''),'TIRA'), 80),
       'Controle Tira', 'Fita Reativa', p.medida, p.modo,
       p.minimo, p.maximo, p.esperado,
       left(coalesce(btrim(c.original->>'manufacturer'),''), 120),
       least(coalesce((c.original->>'created_at')::date, CURRENT_DATE),
             coalesce((c.original->>'valid_until')::date, CURRENT_DATE),
             coalesce(rod.min_data, CURRENT_DATE)),
       greatest(coalesce((c.original->>'valid_until')::date, CURRENT_DATE),
                coalesce((c.original->>'created_at')::date, CURRENT_DATE),
                coalesce(rod.max_data, CURRENT_DATE)),
       c.conjunto_id, p.ordem, c.autor, coalesce((c.original->>'created_at')::timestamptz, c.corte)
FROM novos_uro_conj c
LEFT JOIN LATERAL (
    SELECT min((t.original->>'data_medicao')::date) AS min_data,
           max((t.original->>'data_medicao')::date) AS max_data
    FROM e_uro_tiras t WHERE t.set_id = c.origem_id
) rod ON true
CROSS JOIN LATERAL (
    VALUES
      (1,'pH','pH','intervalo',coalesce((c.original->>'expected_ph_min')::numeric,5.0),coalesce((c.original->>'expected_ph_max')::numeric,8.0),NULL),
      (2,'Densidade','g/mL','intervalo',coalesce((c.original->>'expected_density_min')::numeric,1.005),coalesce((c.original->>'expected_density_max')::numeric,1.030),NULL),
      (3,'Proteínas','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_proteins'),''),'NEGATIVO')),
      (4,'Glicose','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_glucose'),''),'NEGATIVO')),
      (5,'Corpos Cetônicos','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_ketones'),''),'NEGATIVO')),
      (6,'Sangue / Hemoglobina','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_blood'),''),'NEGATIVO')),
      (7,'Urobilinogênio','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_urobilinogen'),''),'NORMAL')),
      (8,'Nitrito','Qualitativo','texto',NULL,NULL,coalesce(nullif(btrim(c.original->>'expected_nitrite'),''),'NEGATIVO'))
) AS p(ordem,nome,medida,modo,minimo,maximo,esperado);

CREATE TEMP TABLE novas_uro_tiras ON COMMIT DROP AS
SELECT t.id AS origem_id, gen_random_uuid() AS grupo_id, cl.destino_id AS conjunto_id,
       t.original, d.org, d.unidade, d.autor, d.corte
FROM e_uro_tiras t
CROSS JOIN destino d
JOIN labs.cq_uro_tira_labbio cl
  ON (cl.organizacao_id,cl.unidade_id,cl.tipo,cl.origem_id)=(d.org,d.unidade,'conjunto',t.set_id)
WHERE NOT EXISTS (SELECT FROM labs.cq_uro_tira_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.tipo,l.origem_id)=(d.org,d.unidade,'rodada',t.id));

INSERT INTO labs.cq_leitura(id,revisao,referencia,data,rodada,valor,observado,nota,motivo,
    grupo,sinais_gravados,vinculo_id,instante,anulada)
SELECT gen_random_uuid(), 1, r.id, (t.original->>'data_medicao')::date,
       'LABBIO-TIRA-' || left(t.origem_id::text, 8),
       CASE WHEN r.ordem=1 THEN (t.original->>'measured_ph')::numeric
            WHEN r.ordem=2 THEN (t.original->>'measured_density')::numeric END,
       CASE WHEN r.ordem=3 THEN coalesce(nullif(btrim(t.original->>'measured_proteins'),''),'NEGATIVO')
            WHEN r.ordem=4 THEN coalesce(nullif(btrim(t.original->>'measured_glucose'),''),'NEGATIVO')
            WHEN r.ordem=5 THEN coalesce(nullif(btrim(t.original->>'measured_ketones'),''),'NEGATIVO')
            WHEN r.ordem=6 THEN coalesce(nullif(btrim(t.original->>'measured_blood'),''),'NEGATIVO')
            WHEN r.ordem=7 THEN coalesce(nullif(btrim(t.original->>'measured_urobilinogen'),''),'NORMAL')
            WHEN r.ordem=8 THEN coalesce(nullif(btrim(t.original->>'measured_nitrite'),''),'NEGATIVO') END,
       left(concat_ws(' · ',
         'Importado do LabBio (Uroanálise Tira)',
         CASE WHEN nullif(btrim(t.original->>'analyst'),'') IS NOT NULL
              THEN 'Analista: ' || btrim(t.original->>'analyst') END,
         CASE WHEN nullif(btrim(t.original->>'reagent_lot_number_snapshot'),'') IS NOT NULL
              THEN 'Lote tira: ' || btrim(t.original->>'reagent_lot_number_snapshot') END,
         CASE WHEN nullif(btrim(t.original->>'corrective_action'),'') IS NOT NULL
              THEN 'Ação: ' || btrim(t.original->>'corrective_action') END,
         nullif(btrim(t.original->>'notes'),'')
       ), 500),
       '', t.grupo_id,
       CASE
         WHEN (r.ordem=1 AND upper(coalesce(t.original->>'status_ph','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=2 AND upper(coalesce(t.original->>'status_density','')) NOT IN ('CONFORME','APROVADO','OK'))
           THEN 'Fora da faixa'
         WHEN (r.ordem=3 AND upper(coalesce(t.original->>'status_proteins','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=4 AND upper(coalesce(t.original->>'status_glucose','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=5 AND upper(coalesce(t.original->>'status_ketones','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=6 AND upper(coalesce(t.original->>'status_blood','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=7 AND upper(coalesce(t.original->>'status_urobilinogen','')) NOT IN ('CONFORME','APROVADO','OK'))
           OR (r.ordem=8 AND upper(coalesce(t.original->>'status_nitrite','')) NOT IN ('CONFORME','APROVADO','OK'))
           THEN 'Divergência'
         ELSE ''
       END,
       t.autor, coalesce((t.original->>'created_at')::timestamptz, t.corte), false
FROM novas_uro_tiras t
JOIN labs.cq_referencia r ON r.conjunto = t.conjunto_id
WHERE (r.ordem=1 AND (t.original->>'measured_ph') IS NOT NULL)
   OR (r.ordem=2 AND (t.original->>'measured_density') IS NOT NULL)
   OR r.ordem BETWEEN 3 AND 8;

INSERT INTO labs.cq_uro_tira_labbio(organizacao_id,unidade_id,tipo,origem_id,destino_id,corte,importado_por,original)
SELECT org, unidade, 'rodada', origem_id, grupo_id, corte, autor, original FROM novas_uro_tiras;

-- 5. Uroanálise · Sedimento Urinário (dupla leitura inter-observador -> labs.cq_sedimento)
CREATE TEMP TABLE novos_sedimentos ON COMMIT DROP AS
SELECT s.id AS origem_id,
       gen_random_uuid() AS sedimento_id,
       (s.original->>'data_medicao')::date AS data,
       upper(left(coalesce(nullif(btrim(s.original->>'patient_code'),''),'LABBIO-'||left(s.id::text,6)), 60)) AS codigo,
       left(coalesce(nullif(btrim(s.original->>'analyst1_name'),''),'Analista 1'), 100) AS primeiro,
       left(coalesce(nullif(btrim(s.original->>'analyst2_name'),''),'Analista 2'), 100) AS segundo,
       jsonb_build_array(
         jsonb_build_object('nome','Leucócitos','a',s.original->>'leukocytes_a1','b',s.original->>'leukocytes_a2',
           'cv',(s.original->>'leukocytes_cv')::numeric,'divergente',upper(coalesce(s.original->>'status_leukocytes','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Hemácias','a',s.original->>'erythrocytes_a1','b',s.original->>'erythrocytes_a2',
           'cv',(s.original->>'erythrocytes_cv')::numeric,'divergente',upper(coalesce(s.original->>'status_erythrocytes','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Bactérias','a',coalesce(s.original->>'bacteria_a1',''),'b',coalesce(s.original->>'bacteria_a2',''),
           'cv',NULL,'divergente',upper(coalesce(s.original->>'status_bacteria','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Células epiteliais','a',coalesce(s.original->>'epithelial_cells_a1',''),'b',coalesce(s.original->>'epithelial_cells_a2',''),
           'cv',NULL,'divergente',upper(coalesce(s.original->>'status_epithelial_cells','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Filamentos de muco','a',coalesce(s.original->>'mucus_threads_a1',''),'b',coalesce(s.original->>'mucus_threads_a2',''),
           'cv',NULL,'divergente',upper(coalesce(s.original->>'status_mucus_threads','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Cristais','a',coalesce(s.original->>'crystals_a1',''),'b',coalesce(s.original->>'crystals_a2',''),
           'cv',NULL,'divergente',upper(coalesce(s.original->>'status_crystals','')) NOT IN ('CONFORME','APROVADO','OK')),
         jsonb_build_object('nome','Outros','a',coalesce(s.original->>'others_a1',''),'b',coalesce(s.original->>'others_a2',''),
           'cv',NULL,'divergente',upper(coalesce(s.original->>'status_others','')) NOT IN ('CONFORME','APROVADO','OK'))
       ) AS itens,
       left(coalesce(btrim(s.original->>'corrective_action'),''), 500) AS acao,
       left(concat_ws(' · ','Importado do LabBio (Sedimento)',nullif(btrim(s.original->>'notes'),'')), 500) AS nota,
       coalesce((s.original->>'created_at')::timestamptz, d.corte) AS criado_em,
       s.original, d.org, d.unidade, d.autor, d.corte
FROM e_uro_sed s CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.cq_uro_sedimento_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,s.id));

INSERT INTO labs.cq_sedimento(id,organizacao_id,unidade_id,vinculo_id,criado_em,data,codigo,
    primeiro,segundo,limite,itens,acao,nota)
SELECT sedimento_id, org, unidade, autor, criado_em, data, codigo,
       primeiro, segundo, 20, itens, acao, nota
FROM novos_sedimentos;

INSERT INTO labs.cq_uro_sedimento_labbio(organizacao_id,unidade_id,origem_id,sedimento_id,corte,importado_por,original)
SELECT org, unidade, origem_id, sedimento_id, corte, autor, original FROM novos_sedimentos;

SELECT jsonb_build_object(
    'novos_imuno_conjuntos', (SELECT count(*) FROM novos_imuno_conj),
    'novos_imuno_itens', (SELECT count(*) FROM novos_imuno_itens),
    'novos_imuno_resultados', (SELECT count(*) FROM novos_imuno_res),
    'novos_imuno_legado', (SELECT count(*) FROM leituras_imuno_leg_map),
    'novos_uro_conjuntos', (SELECT count(*) FROM novos_uro_conj),
    'novas_uro_tiras', (SELECT count(*) FROM novas_uro_tiras),
    'novos_uro_sedimentos', (SELECT count(*) FROM novos_sedimentos)
);

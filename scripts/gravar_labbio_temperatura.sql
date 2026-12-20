-- Carga idempotente de Temperatura (pontos, medições e fotos) em pg_temp.
SET LOCAL search_path=pg_catalog,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='60s';
LOCK TABLE labs.temperatura_ponto_labbio, labs.temperatura_medicao_labbio IN SHARE ROW EXCLUSIVE MODE;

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
      AND m.modulo='manutencao_temperaturas' AND m.habilitado
    FOR SHARE OF o,u,v,a,i,m
  ) THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
END $$;

CREATE TEMP TABLE entrada_pontos ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'pontos') obj;
ALTER TABLE entrada_pontos ADD PRIMARY KEY (id);

CREATE TEMP TABLE entrada_medicoes ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,
       (obj->>'location_id')::uuid AS location_id,
       obj - 'photo_max_hex' - 'photo_min_hex' AS original,
       obj->>'photo_max_tipo' AS photo_max_tipo,
       obj->>'photo_max_nome' AS photo_max_nome,
       CASE WHEN nullif(obj->>'photo_max_hex','') IS NOT NULL THEN decode(obj->>'photo_max_hex','hex') END AS photo_max_dados,
       obj->>'photo_min_tipo' AS photo_min_tipo,
       obj->>'photo_min_nome' AS photo_min_nome,
       CASE WHEN nullif(obj->>'photo_min_hex','') IS NOT NULL THEN decode(obj->>'photo_min_hex','hex') END AS photo_min_dados
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'medicoes') obj;
ALTER TABLE entrada_medicoes ADD PRIMARY KEY (id);
ALTER TABLE entrada_medicoes ADD FOREIGN KEY (location_id) REFERENCES entrada_pontos(id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM entrada_pontos) THEN RAISE EXCEPTION 'HX_VAZIO'; END IF;
  IF EXISTS (SELECT FROM labs.temperatura_ponto_labbio l JOIN entrada_pontos e ON e.id=l.origem_id
             CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
     OR EXISTS (SELECT FROM labs.temperatura_medicao_labbio l JOIN entrada_medicoes e ON e.id=l.origem_id
                CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
    THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
  IF EXISTS (SELECT FROM labs.temperatura_ponto_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) THEN
    IF EXISTS (
      SELECT FROM entrada_pontos e FULL JOIN (SELECT l.* FROM labs.temperatura_ponto_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) OR EXISTS (
      SELECT FROM entrada_medicoes e FULL JOIN (SELECT m.* FROM labs.temperatura_medicao_labbio m JOIN destino d
        ON (m.organizacao_id,m.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) THEN RAISE EXCEPTION 'HX_CORTE_ALTERADO'; END IF;
  END IF;
END $$;

CREATE TEMP TABLE novos_pontos ON COMMIT DROP AS
SELECT e.id AS origem_id, gen_random_uuid() AS ponto_id, e.original, d.org, d.unidade, d.autor, d.corte
FROM entrada_pontos e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.temperatura_ponto_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

INSERT INTO labs.temperatura_ponto(id,organizacao_id,unidade_id,codigo,nome,categoria,area,
    min_temp,max_temp,min_umidade,max_umidade,termometro,certificado,validade_calibracao,
    frequencia,ativo,observacoes,envio,criado_por)
SELECT ponto_id, org, unidade,
       left(upper(trim(original->>'code')), 50),
       left(trim(original->>'name'), 100),
       CASE WHEN upper(coalesce(original->>'category','')) IN ('GELADEIRA','FREEZER','ESTUFA','BANHO_MARIA','AMBIENTE','OUTRO')
            THEN upper(original->>'category') ELSE 'OUTRO' END,
       left(coalesce(nullif(upper(trim(original->>'area')),''), 'GERAL'), 40),
       (original->>'min_temp_target')::numeric(5,2),
       (original->>'max_temp_target')::numeric(5,2),
       (original->>'min_humidity_target')::numeric(5,2),
       (original->>'max_humidity_target')::numeric(5,2),
       left(coalesce(original->>'thermometer_code',''), 100),
       left(coalesce(original->>'calibration_cert_number',''), 100),
       (original->>'calibration_due_date')::date,
       CASE WHEN upper(coalesce(original->>'frequency','')) IN ('DIARIO_1X','DIARIO_2X','DIARIO_3X','SEMANAL')
            THEN upper(original->>'frequency') ELSE 'DIARIO_1X' END,
       coalesce((original->>'active')::boolean, true),
       left(coalesce(original->>'notes',''), 500),
       gen_random_uuid(), autor
FROM novos_pontos;

INSERT INTO labs.temperatura_ponto_labbio(organizacao_id,unidade_id,origem_id,ponto_id,corte,importado_por,original)
SELECT org, unidade, origem_id, ponto_id, corte, autor, original FROM novos_pontos;

CREATE TEMP TABLE novas_medicoes ON COMMIT DROP AS
SELECT e.id AS origem_id, gen_random_uuid() AS medicao_id, lp.ponto_id, e.original,
       e.photo_max_tipo, e.photo_max_nome, e.photo_max_dados,
       e.photo_min_tipo, e.photo_min_nome, e.photo_min_dados,
       d.org, d.unidade, d.autor, d.corte
FROM entrada_medicoes e CROSS JOIN destino d
JOIN labs.temperatura_ponto_labbio lp
  ON (lp.organizacao_id,lp.unidade_id,lp.origem_id)=(d.org,d.unidade,e.location_id)
WHERE NOT EXISTS (SELECT FROM labs.temperatura_medicao_labbio m
                  WHERE (m.organizacao_id,m.unidade_id,m.origem_id)=(d.org,d.unidade,e.id));

INSERT INTO labs.temperatura_medicao(id,organizacao_id,unidade_id,ponto_id,envio,data,hora,periodo,
    temp_min,temp_max,temp_atual,temp_min_in,temp_max_in,umidade,situacao,acao_corretiva,observacoes,
    foto_max_tipo,foto_max_nome,foto_max_dados,foto_min_tipo,foto_min_nome,foto_min_dados,vinculo_id,criado_em)
SELECT medicao_id, org, unidade, ponto_id, gen_random_uuid(),
       (original->>'date')::date,
       (original->>'time')::time,
       CASE WHEN upper(coalesce(original->>'period','')) IN ('UNICO','MANHA','TARDE','NOITE')
            THEN upper(original->>'period') ELSE 'UNICO' END,
       least((original->>'temp_min')::numeric(5,2), (original->>'temp_max')::numeric(5,2)),
       greatest((original->>'temp_min')::numeric(5,2), (original->>'temp_max')::numeric(5,2)),
       (original->>'temp_current')::numeric(5,2),
       CASE WHEN (original->>'temp_min_in') IS NOT NULL AND (original->>'temp_max_in') IS NOT NULL
            THEN least((original->>'temp_min_in')::numeric(5,2), (original->>'temp_max_in')::numeric(5,2))
            ELSE (original->>'temp_min_in')::numeric(5,2) END,
       CASE WHEN (original->>'temp_min_in') IS NOT NULL AND (original->>'temp_max_in') IS NOT NULL
            THEN greatest((original->>'temp_min_in')::numeric(5,2), (original->>'temp_max_in')::numeric(5,2))
            ELSE (original->>'temp_max_in')::numeric(5,2) END,
       (original->>'humidity')::numeric(5,2),
       CASE WHEN upper(coalesce(original->>'status',''))='NAO_CONFORME' THEN 'NAO_CONFORME' ELSE 'CONFORME' END,
       left(coalesce(original->>'action_taken',''), 500),
       left(concat_ws(' · ',
            CASE WHEN nullif(trim(coalesce(original->>'responsible','')),'') IS NOT NULL
                 THEN 'Responsável LabBio: '||trim(original->>'responsible') END,
            nullif(trim(coalesce(original->>'notes','')),'')), 500),
       photo_max_tipo, left(photo_max_nome, 160), photo_max_dados,
       photo_min_tipo, left(photo_min_nome, 160), photo_min_dados,
       autor, coalesce((original->>'created_at')::timestamptz, corte)
FROM novas_medicoes;

INSERT INTO labs.temperatura_evento(organizacao_id,unidade_id,medicao_id,revisao,acao,vinculo_id,motivo,snapshot,instante)
SELECT m.organizacao_id, m.unidade_id, m.id, 1, 'registrar', n.autor, 'Importação histórica do LabBio',
       jsonb_build_object('data',m.data,'hora',to_char(m.hora,'HH24:MI'),'periodo',m.periodo,
           'tempMin',m.temp_min,'tempMax',m.temp_max,'tempAtual',m.temp_atual,
           'tempMinIn',m.temp_min_in,'tempMaxIn',m.temp_max_in,'umidade',m.umidade,
           'situacao',m.situacao,'acaoCorretiva',m.acao_corretiva,'observacoes',m.observacoes,
           'temFotoMax',m.foto_max_dados IS NOT NULL,'temFotoMin',m.foto_min_dados IS NOT NULL,
           'anulada',false),
       m.criado_em
FROM novas_medicoes n JOIN labs.temperatura_medicao m ON m.id=n.medicao_id;

INSERT INTO labs.temperatura_medicao_labbio(organizacao_id,unidade_id,origem_id,medicao_id,corte,importado_por,original)
SELECT org, unidade, origem_id, medicao_id, corte, autor, original FROM novas_medicoes;

SELECT jsonb_build_object(
    'novos_pontos', (SELECT count(*) FROM novos_pontos),
    'novas_medicoes', (SELECT count(*) FROM novas_medicoes),
    'novas_fotos', (SELECT count(photo_max_dados) + count(photo_min_dados) FROM novas_medicoes)
);

-- Carga idempotente de Manutenções do LabBio em labs.registro (rotina='equipamentos').
SET LOCAL search_path=pg_catalog,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='45s';
LOCK TABLE labs.manutencao_labbio IN SHARE ROW EXCLUSIVE MODE;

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

CREATE TEMP TABLE entrada ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id, obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'registros') obj;
ALTER TABLE entrada ADD PRIMARY KEY (id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM entrada) THEN RAISE EXCEPTION 'HX_VAZIO'; END IF;
  IF EXISTS (SELECT FROM labs.manutencao_labbio l JOIN entrada e ON e.id=l.origem_id
             CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
    THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
  IF EXISTS (SELECT FROM labs.manutencao_labbio l JOIN destino d ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) THEN
    IF EXISTS (
      SELECT FROM entrada e FULL JOIN (SELECT l.* FROM labs.manutencao_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) THEN RAISE EXCEPTION 'HX_CORTE_ALTERADO'; END IF;
  END IF;
END $$;

CREATE TEMP TABLE novos ON COMMIT DROP AS
SELECT e.id AS origem_id, gen_random_uuid() AS registro_id, e.original, d.org, d.unidade, d.autor, d.corte,
       (e.original->>'date')::date AS realizada,
       (e.original->>'next_date')::date AS proxima
FROM entrada e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.manutencao_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

INSERT INTO labs.registro(id,organizacao_id,unidade_id,rotina,saldo,nome,codigo,prazo,encerrado,
    fabricante,modelo,serie,localizacao,manutencao_tipo,manutencao_tecnico,manutencao_data)
SELECT registro_id, org, unidade, 'equipamentos', 0,
       left(trim(original->>'equipment'), 100),
       'LABBIO-' || upper(left(replace(origem_id::text,'-',''), 10)),
       CASE WHEN proxima IS NOT NULL AND proxima > realizada THEN proxima ELSE coalesce(proxima, realizada) END,
       NOT (proxima IS NOT NULL AND proxima > realizada),
       '', '', '', '',
       CASE upper(trim(coalesce(original->>'type','')))
         WHEN 'PREVENTIVA' THEN 'Preventiva'
         WHEN 'CORRETIVA' THEN 'Corretiva'
         WHEN 'CALIBRACAO' THEN 'Calibração'
         WHEN 'CALIBRAÇÃO' THEN 'Calibração'
         ELSE 'Não informado'
       END,
       left(coalesce(trim(original->>'technician'),''), 100),
       realizada
FROM novos;

INSERT INTO labs.movimento(envio,registro_id,revisao,vinculo_id,acao,quantidade,prazo,nota,data,cadastro,instante)
SELECT gen_random_uuid(), r.id, 1, n.autor, 'importar', 0, r.prazo,
       left(coalesce(nullif(trim(n.original->>'notes'),''),'Registro histórico importado do LabBio'), 240),
       r.manutencao_data,
       jsonb_build_object('nome',r.nome,'codigo',r.codigo,'tipo',r.manutencao_tipo,
           'tecnico',r.manutencao_tecnico,'modelo',r.modelo,'serie',r.serie,
           'fabricante',r.fabricante,'localizacao',r.localizacao,'encerrado',r.encerrado),
       coalesce((n.original->>'created_at')::timestamptz, n.corte)
FROM novos n JOIN labs.registro r ON r.id=n.registro_id;

INSERT INTO labs.manutencao_labbio(organizacao_id,unidade_id,origem_id,registro_id,corte,importado_por,original)
SELECT org, unidade, origem_id, registro_id, corte, autor, original FROM novos;

SELECT jsonb_build_object('novos_registros', (SELECT count(*) FROM novos));

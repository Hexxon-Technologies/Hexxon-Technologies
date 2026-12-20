-- Parte interna do importador. O Python abre a transação e carrega apenas pg_temp.
SET LOCAL search_path=pg_catalog,pg_temp;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='45s';
LOCK TABLE labs.estoque_labbio, labs.movimento_labbio IN SHARE ROW EXCLUSIVE MODE;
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
      AND m.modulo='estoque_reagentes' AND m.habilitado
    FOR SHARE OF o,u,v,a,i,m
  ) THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
END $$;

CREATE TEMP TABLE entrada ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,obj-'pendencias' AS original,
       ARRAY(SELECT jsonb_array_elements_text(obj->'pendencias')) AS pendencias
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'lotes') obj;
ALTER TABLE entrada ADD PRIMARY KEY(id);
CREATE TEMP TABLE eventos ON COMMIT DROP AS
SELECT (obj->>'id')::uuid AS id,(obj->>'reagent_lot_id')::uuid AS lote,obj AS original
FROM pacote CROSS JOIN LATERAL jsonb_array_elements(dados->'movimentos') obj;
ALTER TABLE eventos ADD PRIMARY KEY(id);
ALTER TABLE eventos ADD FOREIGN KEY(lote) REFERENCES entrada(id);
ALTER TABLE eventos ALTER COLUMN lote SET NOT NULL;

DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM entrada) THEN RAISE EXCEPTION 'HX_VAZIO'; END IF;
  -- Esta instalação pertence a uma única unidade. Impedir reatribuição acidental.
  IF EXISTS (SELECT FROM labs.estoque_labbio l JOIN entrada e ON e.id=l.origem_id
             CROSS JOIN destino d WHERE (l.organizacao_id,l.unidade_id)<>(d.org,d.unidade))
    THEN RAISE EXCEPTION 'HX_ESCOPO'; END IF;
  IF EXISTS (SELECT FROM labs.estoque_labbio l JOIN destino d
             ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) THEN
    IF EXISTS (
      SELECT FROM entrada e FULL JOIN (SELECT l.* FROM labs.estoque_labbio l JOIN destino d
        ON (l.organizacao_id,l.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original OR a.pendencias IS DISTINCT FROM e.pendencias
    ) OR EXISTS (
      SELECT FROM eventos e FULL JOIN (SELECT m.* FROM labs.movimento_labbio m JOIN destino d
        ON (m.organizacao_id,m.unidade_id)=(d.org,d.unidade)) a ON a.origem_id=e.id
      WHERE a.original IS DISTINCT FROM e.original
    ) THEN RAISE EXCEPTION 'HX_CORTE_ALTERADO'; END IF;
  END IF;
END $$;

CREATE TEMP TABLE novos ON COMMIT DROP AS
SELECT e.*,d.org,d.unidade,d.autor,d.corte,
       CASE WHEN cardinality(e.pendencias)=0 THEN gen_random_uuid() END AS registro
FROM entrada e CROSS JOIN destino d
WHERE NOT EXISTS (SELECT FROM labs.estoque_labbio l
                  WHERE (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id));

-- O índice natural da Hexxon barra a colisão com lotes nativos. Nunca fazer upsert por nome.
INSERT INTO labs.registro(id,organizacao_id,unidade_id,rotina,nome,codigo,prazo,saldo,em_uso,encerrado,
                          fabricante,categoria,temperatura,localizacao,fornecedor,recebimento,abertura)
SELECT registro,org,unidade,'reagentes',trim(original->>'name'),trim(original->>'lot_number'),
       (original->>'expiry_date')::date,(original->>'units_in_stock')::int,(original->>'units_in_use')::int,
       original->>'status'='inativo',trim(original->>'manufacturer'),original->>'category',
       original->>'storage_temp',original->>'location',coalesce(original->>'supplier',''),
       (original->>'received_date')::date,(original->>'opened_date')::date
FROM novos WHERE registro IS NOT NULL;

INSERT INTO labs.estoque_labbio(organizacao_id,unidade_id,origem_id,registro_id,corte,importado_por,original,pendencias)
SELECT org,unidade,id,registro,corte,autor,original,pendencias FROM novos;
INSERT INTO labs.movimento_labbio(organizacao_id,unidade_id,origem_id,lote_origem,original)
SELECT n.org,n.unidade,e.id,e.lote,e.original FROM eventos e JOIN novos n ON n.id=e.lote;

INSERT INTO labs.movimento(envio,registro_id,revisao,vinculo_id,acao,quantidade,prazo,nota,saldo,em_uso,abertura)
SELECT gen_random_uuid(),r.id,1,n.autor,'importar',0,r.prazo,'Saldo no corte do LabBio',r.saldo,r.em_uso,r.abertura
FROM novos n JOIN labs.registro r ON r.id=n.registro;

DO $$
BEGIN
  IF EXISTS (SELECT FROM entrada e CROSS JOIN destino d LEFT JOIN labs.estoque_labbio l
             ON (l.organizacao_id,l.unidade_id,l.origem_id)=(d.org,d.unidade,e.id)
             LEFT JOIN labs.movimento m ON m.registro_id=l.registro_id AND m.revisao=1
             WHERE l.original IS DISTINCT FROM e.original OR l.pendencias IS DISTINCT FROM e.pendencias
               OR (l.registro_id IS NOT NULL AND (m.acao IS DISTINCT FROM 'importar'
                   OR m.saldo IS DISTINCT FROM (e.original->>'units_in_stock')::int
                   OR m.em_uso IS DISTINCT FROM (e.original->>'units_in_use')::int)))
    OR EXISTS (SELECT FROM eventos e CROSS JOIN destino d LEFT JOIN labs.movimento_labbio m
               ON (m.organizacao_id,m.unidade_id,m.origem_id)=(d.org,d.unidade,e.id)
               WHERE m.original IS DISTINCT FROM e.original)
    THEN RAISE EXCEPTION 'HX_CONFERENCIA'; END IF;
END $$;
SELECT jsonb_build_object('novos_lotes',count(registro),'novas_pendencias',count(*)-count(registro),
       'novos_movimentos_legados',(SELECT count(*) FROM eventos e JOIN novos n ON n.id=e.lote),
       'novos_saldos_iniciais',count(registro)) FROM novos;

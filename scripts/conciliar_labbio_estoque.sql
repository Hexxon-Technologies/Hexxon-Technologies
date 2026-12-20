-- Um único SELECT em snapshot consistente. Sem dados individuais na saída.
WITH lotes AS (
  SELECT id,name,lot_number,manufacturer,category,expiry_date,storage_temp,status,
         created_at,updated_at,location,supplier,received_date,opened_date,units_in_stock,
         units_in_use,archived_at,archived_by,needs_stock_review
  FROM public.reagent_lots
), movimentos AS (
  SELECT id,reagent_lot_id,type,quantity,responsible,notes,created_at,previous_stock,
         reason,previous_units_in_stock,previous_units_in_use,event_date
  FROM public.stock_movements
), corte AS (
  SELECT (statement_timestamp() AT TIME ZONE 'America/Sao_Paulo')::date AS hoje
), passos AS (
  SELECT m.*,
    count(*) OVER (PARTITION BY reagent_lot_id,created_at) AS empate,
    lead(id) OVER w AS proximo,
    lead(coalesce(previous_units_in_stock,previous_stock)) OVER w AS prox_fechadas,
    lead(previous_units_in_use) OVER w AS prox_abertas,
    coalesce(previous_units_in_stock,previous_stock) +
      CASE type WHEN 'ENTRADA' THEN quantity WHEN 'SAIDA' THEN -quantity
                WHEN 'ABERTURA' THEN -1 WHEN 'FECHAMENTO' THEN 1 ELSE 0 END AS fechadas,
    previous_units_in_use +
      CASE type WHEN 'ABERTURA' THEN 1 WHEN 'FECHAMENTO' THEN -1
                WHEN 'CONSUMO' THEN -quantity ELSE 0 END AS abertas
  FROM movimentos m WINDOW w AS (PARTITION BY reagent_lot_id ORDER BY created_at,id)
), trilha AS (
  SELECT l.id, count(*) AS total,
    bool_or(p.empate>1) AS ordem,
    bool_or(p.type IS NULL OR p.type NOT IN ('ENTRADA','SAIDA','ABERTURA','FECHAMENTO','CONSUMO','AJUSTE')
       OR p.created_at IS NULL OR p.event_date>hoje OR p.quantity IS NULL
       OR NOT (p.quantity BETWEEN 0 AND 100000000 AND p.quantity=trunc(p.quantity))
       OR (p.type IN ('ABERTURA','FECHAMENTO') AND p.quantity<>1)
       OR (p.type='AJUSTE' AND (p.quantity<>0 OR nullif(trim(p.reason),'') IS NULL))
       OR (p.type<>'AJUSTE' AND p.quantity=0)
       OR (p.previous_stock IS NULL AND (p.previous_units_in_stock IS NULL OR p.previous_units_in_use IS NULL))
       OR (p.previous_stock IS NOT NULL AND (p.previous_units_in_stock IS NOT NULL OR p.previous_units_in_use IS NOT NULL
           OR p.previous_stock<>trunc(p.previous_stock) OR p.previous_stock NOT BETWEEN 0 AND 100000000
           OR p.type NOT IN ('ENTRADA','SAIDA','AJUSTE')))
       OR p.previous_units_in_stock NOT BETWEEN 0 AND 100000000
       OR p.previous_units_in_use NOT BETWEEN 0 AND 100000000) AS formato,
    bool_or(p.type<>'AJUSTE' AND (
       p.fechadas NOT BETWEEN 0 AND 100000000 OR p.abertas NOT BETWEEN 0 AND 100000000
       OR p.fechadas<>CASE WHEN proximo IS NULL THEN l.units_in_stock ELSE prox_fechadas END
       OR p.abertas<>CASE WHEN proximo IS NULL THEN l.units_in_use ELSE prox_abertas END
    )) AS divergencia,
    bool_or(p.previous_stock IS NOT NULL) AS parcial
  FROM passos p JOIN lotes l ON l.id=p.reagent_lot_id CROSS JOIN corte GROUP BY l.id
), avaliados AS (
  SELECT l.id, coalesce(t.total,0) AS eventos, coalesce(t.parcial,false) AS parcial,
    array_remove(ARRAY[
      CASE WHEN nullif(trim(name),'') IS NULL OR length(name)>255 OR nullif(trim(lot_number),'') IS NULL
             OR concat(name,lot_number,manufacturer,location,supplier) ~ '[[:cntrl:]]'
             OR length(lot_number)>255 OR nullif(trim(manufacturer),'') IS NULL OR length(manufacturer)>128
             OR nullif(trim(location),'') IS NULL OR length(location)>128 OR length(supplier)>128
             OR category IS NULL OR category NOT IN ('Bioquímica','Hematologia','Imunologia','Parasitologia',
                'Microbiologia','Uroanálise','Kit Diagnóstico','Controle CQ','Calibrador','Geral')
             OR storage_temp IS NULL OR storage_temp NOT IN ('2-8°C','15-25°C (Ambiente)','-20°C','-80°C')
             THEN 'cadastro' END,
      CASE WHEN count(*) OVER (PARTITION BY upper(trim(name)),upper(trim(lot_number)),upper(trim(manufacturer)))>1
             THEN 'chave_repetida' END,
      CASE WHEN expiry_date IS NULL OR received_date>expiry_date OR opened_date>expiry_date
             OR received_date>opened_date OR received_date>hoje OR opened_date>hoje OR archived_at>hoje
             OR (units_in_use>0 AND opened_date IS NULL) THEN 'datas' END,
      CASE WHEN units_in_stock IS NULL OR units_in_use IS NULL OR units_in_stock NOT BETWEEN 0 AND 100000000
             OR units_in_use NOT BETWEEN 0 AND 100000000 THEN 'saldo_invalido' END,
      CASE WHEN status IS DISTINCT FROM CASE WHEN archived_at IS NOT NULL THEN 'inativo'
              WHEN expiry_date<hoje THEN 'vencido' WHEN units_in_use>0 THEN 'em_uso' ELSE 'em_estoque' END
             THEN 'situacao' END,
      CASE WHEN needs_stock_review THEN 'revisao_origem' END,
      CASE WHEN t.ordem THEN 'ordem_ambigua' END,
      CASE WHEN t.formato THEN 'movimento_invalido' END,
      CASE WHEN t.divergencia THEN 'saldo_divergente' END
    ],NULL) AS pendencias
  FROM lotes l LEFT JOIN trilha t ON t.id=l.id CROSS JOIN corte
)
-- RESULTADO
SELECT jsonb_build_object(
  'data', (SELECT hoje FROM corte),
  'lotes', count(*), 'movimentos', (SELECT count(*) FROM movimentos),
  'arquivados', count(*) FILTER(WHERE archived_at IS NOT NULL),
  'pendentes_arquivados',count(*) FILTER(WHERE archived_at IS NOT NULL AND cardinality(pendencias)>0),
  'aptos_vencidos',count(*) FILTER(WHERE status='vencido' AND cardinality(pendencias)=0),
  'aptos_sem_movimentos',count(*) FILTER(WHERE eventos=0 AND cardinality(pendencias)=0),
  'aptos_legado_parcial',count(*) FILTER(WHERE parcial AND cardinality(pendencias)=0),
  'motivos_ativos',(SELECT jsonb_object_agg(motivo,n) FROM (
    SELECT motivo,count(*) n FROM avaliados JOIN lotes USING(id) CROSS JOIN LATERAL unnest(pendencias) motivo
    WHERE archived_at IS NULL GROUP BY motivo) g),
  'fechadas',sum(units_in_stock),'em_uso',sum(units_in_use),
  'sem_movimentos', count(*) FILTER(WHERE eventos=0),
  'legado_parcial',count(*) FILTER(WHERE parcial),
  'sem_data', (SELECT count(*) FROM movimentos WHERE event_date IS NULL),
  'orfaos', (SELECT count(*) FROM movimentos m LEFT JOIN lotes l ON l.id=m.reagent_lot_id WHERE l.id IS NULL),
  'aptos_ativos_no_prazo',count(*) FILTER(WHERE cardinality(pendencias)=0 AND status IN ('em_uso','em_estoque')),
  'fechadas_ativas_no_prazo',coalesce(sum(units_in_stock) FILTER(WHERE cardinality(pendencias)=0 AND status IN ('em_uso','em_estoque')),0),
  'abertas_ativas_no_prazo',coalesce(sum(units_in_use) FILTER(WHERE cardinality(pendencias)=0 AND status IN ('em_uso','em_estoque')),0),
  'pendentes',count(*) FILTER(WHERE cardinality(pendencias)>0),
  'pendentes_movimentos',coalesce(sum(eventos) FILTER(WHERE cardinality(pendencias)>0),0),
  'aptos',count(*) FILTER(WHERE cardinality(pendencias)=0),
  'aptos_movimentos',coalesce(sum(eventos) FILTER(WHERE cardinality(pendencias)=0),0),
  'aptos_fechadas',coalesce(sum(units_in_stock) FILTER(WHERE cardinality(pendencias)=0),0),
  'aptos_em_uso',coalesce(sum(units_in_use) FILTER(WHERE cardinality(pendencias)=0),0),
  'motivos',(SELECT jsonb_object_agg(motivo,n) FROM (
    SELECT motivo,count(*) n FROM avaliados CROSS JOIN LATERAL unnest(pendencias) motivo GROUP BY motivo) g),
  'meses_registro',(SELECT jsonb_object_agg(mes,n) FROM (
    SELECT to_char(created_at AT TIME ZONE 'America/Sao_Paulo','YYYY-MM') mes,count(*) n
    FROM movimentos GROUP BY 1) g)
) AS resumo FROM avaliados JOIN lotes USING(id);

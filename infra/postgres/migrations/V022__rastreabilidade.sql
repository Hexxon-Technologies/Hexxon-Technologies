-- Busca por lote e última versão da medição, inclusive quando foi anulada.
CREATE INDEX cq_por_reagente ON labs.cq_leitura(reagente_id,id,revisao DESC)
    WHERE reagente_id IS NOT NULL;

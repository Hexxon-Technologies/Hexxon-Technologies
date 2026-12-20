ALTER TABLE labs.cq_leitura
    ADD COLUMN grupo uuid,
    ADD COLUMN reagente_id uuid REFERENCES labs.registro,
    ADD COLUMN segunda_leitura numeric,
    ADD COLUMN segundo_autor text,
    ADD COLUMN primeira_leitura numeric;
CREATE INDEX cq_grupo ON labs.cq_leitura(grupo) WHERE grupo IS NOT NULL;

ALTER TABLE labs.cq_referencia
    ADD COLUMN limite numeric CHECK (limite>=0),
    ADD COLUMN fabricante text NOT NULL DEFAULT '';

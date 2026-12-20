ALTER TABLE labs.cq_referencia
    ADD COLUMN conjunto uuid,
    ADD COLUMN ordem integer,
    ADD CONSTRAINT cq_ordem_conjunto CHECK (
        (conjunto IS NULL AND ordem IS NULL) OR
        (conjunto IS NOT NULL AND ordem IS NOT NULL AND ordem BETWEEN 1 AND 50)
    ),
    ADD CONSTRAINT cq_posicao UNIQUE (conjunto, ordem);

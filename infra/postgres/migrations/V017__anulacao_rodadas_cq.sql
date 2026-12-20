ALTER TABLE labs.cq_leitura
    DROP CONSTRAINT cq_anulacao_justificada,
    ADD CONSTRAINT cq_anulacao_justificada CHECK (
        NOT anulada OR (revisao>1 AND btrim(motivo)<>'')
    );

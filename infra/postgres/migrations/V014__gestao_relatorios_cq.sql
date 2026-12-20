ALTER TABLE labs.cq_relatorio ADD COLUMN resumo text
    GENERATED ALWAYS AS (encode(sha256(arquivo),'hex')) STORED;

CREATE TABLE labs.cq_evento (
    relatorio uuid NOT NULL REFERENCES labs.cq_relatorio,
    revisao integer NOT NULL CHECK (revisao>0),
    acao text NOT NULL CHECK (acao IN ('assinar','cancelar','classificar')),
    detalhe text NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    nome text NOT NULL,
    autor text NOT NULL,
    papel text NOT NULL,
    resumo text NOT NULL CHECK (length(resumo)=64),
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(relatorio,revisao)
);
CREATE UNIQUE INDEX cq_evento_unico ON labs.cq_evento(relatorio,acao)
    WHERE acao IN ('assinar','cancelar');

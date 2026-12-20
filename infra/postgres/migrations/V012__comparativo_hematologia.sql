CREATE TABLE labs.cq_comparativo (
    ficha uuid NOT NULL,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT now(),
    data_bio date NOT NULL,
    data_pad date,
    registro_bio text NOT NULL,
    registro_pad text NOT NULL,
    modo text NOT NULL CHECK (modo IN ('bio','intervalo','porcentagem')),
    analito text NOT NULL,
    bio numeric NOT NULL,
    pad numeric,
    minimo numeric,
    maximo numeric,
    percentual numeric,
    PRIMARY KEY (ficha,analito),
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id),
    CHECK (modo <> 'intervalo' OR (minimo IS NOT NULL AND maximo IS NOT NULL AND minimo < maximo)),
    CHECK (modo <> 'porcentagem' OR (percentual IS NOT NULL AND percentual > 0))
);
CREATE INDEX cq_comparativo_unidade ON labs.cq_comparativo (unidade_id,data_bio DESC);

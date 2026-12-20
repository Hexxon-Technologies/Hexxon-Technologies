CREATE TABLE labs.cq_sedimento (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT now(),
    data date NOT NULL,
    codigo text NOT NULL,
    primeiro text NOT NULL,
    segundo text NOT NULL,
    limite numeric NOT NULL CHECK (limite>0),
    itens jsonb NOT NULL CHECK (jsonb_array_length(itens)=7),
    acao text NOT NULL,
    nota text NOT NULL,
    UNIQUE (unidade_id,data,codigo),
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);

CREATE TABLE labs.cq_relatorio (
    id uuid PRIMARY KEY,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    autor text NOT NULL,
    criado_em timestamptz NOT NULL,
    area text NOT NULL,
    inicio date NOT NULL,
    fim date NOT NULL CHECK (fim>=inicio),
    arquivo bytea NOT NULL,
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);
CREATE INDEX cq_emissoes ON labs.cq_relatorio(unidade_id,area,criado_em DESC);

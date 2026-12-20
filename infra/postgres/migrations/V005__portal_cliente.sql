-- O aceite comercial anterior não concede acesso. O portal exige aceite do próprio profissional.
ALTER TABLE admin.vinculo ADD COLUMN portal_aceito_em timestamptz;

CREATE TABLE admin.conta_cliente (
    pessoa_id uuid PRIMARY KEY REFERENCES admin.pessoa,
    senha_hash text NOT NULL,
    criado_em timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE admin.convite_cliente (
    vinculo_id uuid PRIMARY KEY REFERENCES admin.vinculo,
    resumo char(64) NOT NULL UNIQUE,
    expira_em timestamptz NOT NULL
);

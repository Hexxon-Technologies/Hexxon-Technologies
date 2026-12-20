-- Identidades da equipe Hexxon. Vínculos de clientes não concedem acesso ao painel.
CREATE TABLE admin.operador (
    id uuid PRIMARY KEY,
    email text NOT NULL UNIQUE CHECK (email = lower(email)),
    nome text NOT NULL CHECK (length(nome) BETWEEN 1 AND 100),
    senha_hash text NOT NULL,
    perfil text NOT NULL CHECK (perfil IN ('ADMIN','COMERCIAL','CONSULTA')),
    ativo boolean NOT NULL DEFAULT true,
    versao bigint NOT NULL DEFAULT 1,
    temporaria_ate timestamptz,
    criado_em timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE admin.historico_acesso (
    id uuid PRIMARY KEY,
    autor uuid NOT NULL REFERENCES admin.operador,
    alvo uuid NOT NULL REFERENCES admin.operador,
    acao text NOT NULL,
    instante timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX acesso_recente ON admin.historico_acesso (instante DESC);

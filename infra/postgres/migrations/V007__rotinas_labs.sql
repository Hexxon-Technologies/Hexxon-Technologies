CREATE SCHEMA labs;
CREATE TABLE labs.registro (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    rotina text NOT NULL CHECK (rotina IN ('qualidade','reagentes','equipamentos')),
    nome text NOT NULL CHECK (length(nome) BETWEEN 1 AND 100),
    codigo text NOT NULL CHECK (length(codigo) BETWEEN 1 AND 60),
    prazo date NOT NULL,
    saldo integer NOT NULL CHECK (saldo BETWEEN 0 AND 100000000),
    encerrado boolean NOT NULL DEFAULT false,
    revisao bigint NOT NULL DEFAULT 1,
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id),
    CHECK (rotina='reagentes' OR saldo=0)
);
CREATE UNIQUE INDEX registro_codigo ON labs.registro(unidade_id,rotina,upper(codigo),upper(nome));
CREATE TABLE labs.movimento (
    envio uuid PRIMARY KEY,
    registro_id uuid NOT NULL REFERENCES labs.registro,
    revisao bigint NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    instante timestamptz NOT NULL DEFAULT now(),
    acao text NOT NULL CHECK (acao IN ('criar','entrada','saida','encerrar','reabrir','agendar')),
    quantidade integer NOT NULL,
    prazo date NOT NULL,
    nota text NOT NULL CHECK (length(nota)<=240),
    UNIQUE(registro_id,revisao)
);

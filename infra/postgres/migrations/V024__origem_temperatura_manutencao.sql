-- Tabelas de rastreabilidade de origem para migração idempotente de Temperatura e Manutenções (LabBio → Hexxon Labs).
-- O papel da aplicação (hx_cadastro) não recebe escrita nessas tabelas; a carga ocorre via importador administrativo isolado.

CREATE TABLE labs.temperatura_ponto_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    ponto_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id),
    FOREIGN KEY (organizacao_id, unidade_id, ponto_id)
        REFERENCES labs.temperatura_ponto(organizacao_id, unidade_id, id)
);

CREATE TABLE labs.temperatura_medicao_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    medicao_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id),
    FOREIGN KEY (organizacao_id, unidade_id, medicao_id)
        REFERENCES labs.temperatura_medicao(organizacao_id, unidade_id, id)
);

CREATE TABLE labs.manutencao_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    registro_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id),
    FOREIGN KEY (organizacao_id, unidade_id, registro_id)
        REFERENCES labs.registro(organizacao_id, unidade_id, id)
);

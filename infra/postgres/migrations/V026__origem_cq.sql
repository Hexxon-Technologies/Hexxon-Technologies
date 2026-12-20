-- Rastreabilidade de origem para importação idempotente de Controle de Qualidade (LabBio → Hexxon Labs).
-- Separa registros órfãos/sem referência em pendências sem perder histórico nem contaminar séries ativas.

CREATE TABLE labs.cq_exame_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    exame_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id),
    FOREIGN KEY (organizacao_id, unidade_id, exame_id)
        REFERENCES labs.cq_exame(organizacao_id, unidade_id, id)
);

CREATE TABLE labs.cq_referencia_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    referencia_id uuid NOT NULL UNIQUE REFERENCES labs.cq_referencia(id),
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_leitura_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    leitura_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_pendencia_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    motivo varchar(60) NOT NULL,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

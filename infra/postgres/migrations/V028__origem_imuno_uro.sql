-- Rastreabilidade de origem para importação histórica idempotente de Imunologia e Uroanálise (LabBio → Hexxon Labs).

CREATE TABLE labs.cq_imuno_conjunto_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    conjunto_id uuid NOT NULL UNIQUE,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_imuno_item_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    referencia_id uuid NOT NULL UNIQUE REFERENCES labs.cq_referencia(id),
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_imuno_resultado_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    leitura_id uuid NOT NULL UNIQUE,
    formato varchar(20) NOT NULL CHECK (formato IN ('rodada', 'legado')),
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_uro_tira_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    tipo varchar(16) NOT NULL CHECK (tipo IN ('conjunto', 'rodada')),
    origem_id uuid NOT NULL,
    destino_id uuid NOT NULL,
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, tipo, origem_id)
);

CREATE TABLE labs.cq_uro_sedimento_labbio (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    origem_id uuid NOT NULL,
    sedimento_id uuid NOT NULL UNIQUE REFERENCES labs.cq_sedimento(id),
    corte timestamptz NOT NULL,
    importado_por uuid NOT NULL REFERENCES admin.vinculo,
    original jsonb NOT NULL,
    PRIMARY KEY (organizacao_id, unidade_id, origem_id)
);

CREATE TABLE labs.cq_referencia (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    area text NOT NULL,
    nome text NOT NULL,
    lote text NOT NULL,
    nivel text NOT NULL,
    equipamento text NOT NULL,
    medida text NOT NULL,
    modo text NOT NULL CHECK (modo IN ('desvio','intervalo','percentual','texto')),
    alvo numeric, dp numeric, minimo numeric, maximo numeric, percentual numeric, esperado text,
    inicio date NOT NULL,
    fim date NOT NULL CHECK (fim>=inicio),
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    criada_em timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);
CREATE UNIQUE INDEX cq_serie ON labs.cq_referencia
    (unidade_id,area,lower(nome),lower(lote),lower(nivel),lower(equipamento),inicio);

-- Cada correção preserva a linha anterior e a referência original.
CREATE TABLE labs.cq_leitura (
    id uuid NOT NULL,
    revisao integer NOT NULL CHECK(revisao>0),
    referencia uuid NOT NULL REFERENCES labs.cq_referencia,
    data date NOT NULL,
    rodada text NOT NULL,
    valor numeric,
    observado text,
    nota text NOT NULL,
    motivo text NOT NULL,
    pos_data date,
    pos_valor numeric,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(id,revisao),
    CHECK ((valor IS NULL) <> (observado IS NULL)),
    CHECK ((pos_data IS NULL)=(pos_valor IS NULL) AND pos_data>=data)
);
CREATE UNIQUE INDEX cq_rodada ON labs.cq_leitura(referencia,data,lower(rodada)) WHERE revisao=1;
CREATE INDEX cq_por_serie ON labs.cq_leitura(referencia,id,revisao DESC);

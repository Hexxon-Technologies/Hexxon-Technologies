-- Controle térmico nativo da Plataforma Hexxon (multiempresa e multiunidade).
-- Preserva pontos, calibrações, leituras OUT/IN, umidade, ação corretiva, duas fotos e histórico imutável.

CREATE TABLE labs.temperatura_ponto (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao,
    unidade_id uuid NOT NULL,
    codigo varchar(50) NOT NULL CHECK (btrim(codigo) <> ''),
    nome varchar(100) NOT NULL CHECK (btrim(nome) <> ''),
    categoria varchar(24) NOT NULL
        CHECK (categoria IN ('GELADEIRA','FREEZER','ESTUFA','BANHO_MARIA','AMBIENTE','OUTRO')),
    area varchar(40) NOT NULL DEFAULT 'GERAL' CHECK (btrim(area) <> ''),
    min_temp numeric(5,2) NOT NULL CHECK (min_temp BETWEEN -999.99 AND 999.99),
    max_temp numeric(5,2) NOT NULL CHECK (max_temp BETWEEN -999.99 AND 999.99 AND min_temp <= max_temp),
    min_umidade numeric(5,2),
    max_umidade numeric(5,2),
    termometro varchar(100) NOT NULL DEFAULT '',
    certificado varchar(100) NOT NULL DEFAULT '',
    validade_calibracao date,
    frequencia varchar(20) NOT NULL DEFAULT 'DIARIO_1X'
        CHECK (frequencia IN ('DIARIO_1X','DIARIO_2X','DIARIO_3X','SEMANAL')),
    ativo boolean NOT NULL DEFAULT true,
    observacoes varchar(500) NOT NULL DEFAULT '',
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    envio uuid NOT NULL UNIQUE,
    criado_por uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id),
    CHECK ((min_umidade IS NULL AND max_umidade IS NULL)
        OR (min_umidade IS NOT NULL AND max_umidade IS NOT NULL
            AND min_umidade >= 0 AND max_umidade <= 100 AND min_umidade <= max_umidade))
);

CREATE UNIQUE INDEX temperatura_ponto_codigo_unico
    ON labs.temperatura_ponto (organizacao_id, unidade_id, upper(codigo));

CREATE INDEX temperatura_ponto_unidade_ativo
    ON labs.temperatura_ponto (organizacao_id, unidade_id, ativo, nome);

CREATE TABLE labs.temperatura_medicao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    ponto_id uuid NOT NULL,
    envio uuid NOT NULL UNIQUE,
    data date NOT NULL,
    hora time NOT NULL,
    periodo varchar(20) NOT NULL DEFAULT 'UNICO'
        CHECK (periodo IN ('UNICO','MANHA','TARDE','NOITE')),
    temp_min numeric(5,2) NOT NULL CHECK (temp_min BETWEEN -999.99 AND 999.99),
    temp_max numeric(5,2) NOT NULL CHECK (temp_max BETWEEN -999.99 AND 999.99 AND temp_min <= temp_max),
    temp_atual numeric(5,2) CHECK (temp_atual IS NULL OR temp_atual BETWEEN -999.99 AND 999.99),
    temp_min_in numeric(5,2) CHECK (temp_min_in IS NULL OR temp_min_in BETWEEN -999.99 AND 999.99),
    temp_max_in numeric(5,2) CHECK (temp_max_in IS NULL OR temp_max_in BETWEEN -999.99 AND 999.99),
    umidade numeric(5,2) CHECK (umidade IS NULL OR umidade BETWEEN 0 AND 100),
    situacao varchar(20) NOT NULL CHECK (situacao IN ('CONFORME','NAO_CONFORME')),
    acao_corretiva varchar(500) NOT NULL DEFAULT '',
    observacoes varchar(500) NOT NULL DEFAULT '',
    foto_max_tipo varchar(32) CHECK (foto_max_tipo IS NULL OR foto_max_tipo IN ('image/jpeg','image/png','image/webp')),
    foto_max_nome varchar(160),
    foto_max_dados bytea CHECK (foto_max_dados IS NULL OR octet_length(foto_max_dados) BETWEEN 1 AND 3145728),
    foto_min_tipo varchar(32) CHECK (foto_min_tipo IS NULL OR foto_min_tipo IN ('image/jpeg','image/png','image/webp')),
    foto_min_nome varchar(160),
    foto_min_dados bytea CHECK (foto_min_dados IS NULL OR octet_length(foto_min_dados) BETWEEN 1 AND 3145728),
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    anulada boolean NOT NULL DEFAULT false,
    motivo_anulacao varchar(240) NOT NULL DEFAULT '',
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id, ponto_id)
        REFERENCES labs.temperatura_ponto(organizacao_id, unidade_id, id),
    CHECK (temp_min_in IS NULL OR temp_max_in IS NULL OR temp_min_in <= temp_max_in),
    CHECK ((foto_max_dados IS NULL) = (foto_max_tipo IS NULL)),
    CHECK ((foto_min_dados IS NULL) = (foto_min_tipo IS NULL)),
    CHECK (NOT anulada OR btrim(motivo_anulacao) <> '')
);

CREATE INDEX temperatura_medicao_periodo
    ON labs.temperatura_medicao (organizacao_id, unidade_id, data DESC, hora DESC);

CREATE INDEX temperatura_medicao_ponto
    ON labs.temperatura_medicao (organizacao_id, unidade_id, ponto_id, data DESC);

CREATE TABLE labs.temperatura_evento (
    id bigserial PRIMARY KEY,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    medicao_id uuid NOT NULL,
    revisao bigint NOT NULL CHECK (revisao >= 1),
    acao varchar(20) NOT NULL CHECK (acao IN ('registrar','editar','anular')),
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    motivo varchar(240) NOT NULL DEFAULT '',
    snapshot jsonb NOT NULL,
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (medicao_id, revisao),
    FOREIGN KEY (organizacao_id, unidade_id, medicao_id)
        REFERENCES labs.temperatura_medicao(organizacao_id, unidade_id, id)
);

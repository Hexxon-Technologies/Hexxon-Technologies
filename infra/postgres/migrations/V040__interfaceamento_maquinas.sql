-- Interfaceamento de equipamentos laboratoriais (iniciando com COBAS MIRA)
-- e integração nativa com Controle de Qualidade (Bioquímica) e Manutenção.

CREATE TABLE labs.interfaceamento_maquina (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao(id),
    unidade_id uuid NOT NULL REFERENCES admin.unidade(id),
    nome varchar(100) NOT NULL CHECK (btrim(nome)<>''),
    localizacao varchar(128) NOT NULL DEFAULT '',
    modelo varchar(40) NOT NULL CHECK (modelo IN ('COBAS_MIRA')),
    ativo boolean NOT NULL DEFAULT true,
    token_hash varchar(64) NOT NULL,
    token_prefixo varchar(16) NOT NULL,
    porta_serial varchar(40) NOT NULL DEFAULT 'COM1',
    baud_rate integer NOT NULL DEFAULT 9600 CHECK (baud_rate BETWEEN 300 AND 115200),
    data_bits smallint NOT NULL DEFAULT 7 CHECK (data_bits IN (7,8)),
    paridade varchar(12) NOT NULL DEFAULT 'EVEN' CHECK (paridade IN ('NONE','EVEN','ODD')),
    stop_bits smallint NOT NULL DEFAULT 1 CHECK (stop_bits IN (1,2)),
    timeout_bloco_ms integer NOT NULL DEFAULT 1500 CHECK (timeout_bloco_ms BETWEEN 200 AND 30000),
    mapeamento_exames jsonb NOT NULL DEFAULT '{}'::jsonb,
    ultimo_sinal timestamptz,
    ultimo_ip varchar(64) NOT NULL DEFAULT '',
    criado_por uuid REFERENCES admin.vinculo(id),
    criado_em timestamptz NOT NULL DEFAULT now(),
    atualizado_em timestamptz NOT NULL DEFAULT now(),
    UNIQUE (organizacao_id, unidade_id, nome)
);

CREATE INDEX idx_interfaceamento_maquina_org_uni
    ON labs.interfaceamento_maquina (organizacao_id, unidade_id) WHERE ativo;
CREATE UNIQUE INDEX idx_interfaceamento_maquina_token
    ON labs.interfaceamento_maquina (token_hash);

CREATE TABLE labs.interfaceamento_txt (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    maquina_id uuid NOT NULL REFERENCES labs.interfaceamento_maquina(id) ON DELETE CASCADE,
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao(id),
    unidade_id uuid NOT NULL REFERENCES admin.unidade(id),
    data_rotina date NOT NULL DEFAULT current_date,
    conteudo text NOT NULL,
    origem varchar(24) NOT NULL DEFAULT 'coletor' CHECK (origem IN ('coletor','manual','simulacao')),
    total_blocos integer NOT NULL DEFAULT 0,
    ignorados_pro_ex integer NOT NULL DEFAULT 0,
    ignorados_erro integer NOT NULL DEFAULT 0,
    recebido_em timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_interfaceamento_txt_maquina_data
    ON labs.interfaceamento_txt (maquina_id, data_rotina DESC, recebido_em DESC);

CREATE TABLE labs.interfaceamento_lote (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    maquina_id uuid NOT NULL REFERENCES labs.interfaceamento_maquina(id) ON DELETE CASCADE,
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao(id),
    unidade_id uuid NOT NULL REFERENCES admin.unidade(id),
    data_rotina date NOT NULL,
    total_cq integer NOT NULL DEFAULT 0,
    total_pacientes integer NOT NULL DEFAULT 0,
    total_exames integer NOT NULL DEFAULT 0,
    cq_enviados integer NOT NULL DEFAULT 0,
    cq_grupo_id uuid,
    resumo jsonb NOT NULL DEFAULT '{}'::jsonb,
    conferido_por uuid NOT NULL REFERENCES admin.vinculo(id),
    conferido_em timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_interfaceamento_lote_maquina
    ON labs.interfaceamento_lote (maquina_id, conferido_em DESC);

CREATE TABLE labs.interfaceamento_resultado (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    maquina_id uuid NOT NULL REFERENCES labs.interfaceamento_maquina(id) ON DELETE CASCADE,
    txt_id uuid NOT NULL REFERENCES labs.interfaceamento_txt(id) ON DELETE CASCADE,
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao(id),
    unidade_id uuid NOT NULL REFERENCES admin.unidade(id),
    data_rotina date NOT NULL DEFAULT current_date,
    tipo varchar(16) NOT NULL CHECK (tipo IN ('CQ','PACIENTE')),
    identificador varchar(80) NOT NULL CHECK (btrim(identificador)<>''),
    exame_codigo varchar(40) NOT NULL CHECK (btrim(exame_codigo)<>''),
    valor numeric(18,6) NOT NULL,
    valor_texto varchar(40) NOT NULL,
    unidade_medida varchar(24) NOT NULL DEFAULT '',
    bandeira varchar(32) NOT NULL DEFAULT '',
    status varchar(20) NOT NULL DEFAULT 'PENDENTE'
        CHECK (status IN ('PENDENTE','CONFERIDO','DESCARTADO')),
    lote_conferencia_id uuid REFERENCES labs.interfaceamento_lote(id),
    cq_referencia_id uuid REFERENCES labs.cq_referencia(id),
    cq_leitura_id uuid,
    recebido_em timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_interfaceamento_resultado_pendentes
    ON labs.interfaceamento_resultado (maquina_id, status, tipo, recebido_em);
CREATE INDEX idx_interfaceamento_resultado_lote
    ON labs.interfaceamento_resultado (lote_conferencia_id) WHERE lote_conferencia_id IS NOT NULL;

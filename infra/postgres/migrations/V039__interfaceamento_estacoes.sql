-- V039: Interfaceamento real de equipamentos (estações COM5/TXT, mapas, eventos imutáveis, fila e auditoria).
CREATE TABLE labs.interface_estacao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    nome text NOT NULL,
    modelo text NOT NULL DEFAULT 'COBAS MIRA',
    patrimonio text NOT NULL DEFAULT '',
    adaptador text NOT NULL DEFAULT 'cobas_mira' CHECK (adaptador IN ('cobas_mira')),
    modo text NOT NULL DEFAULT 'ensaio' CHECK (modo IN ('ensaio','somente_leitura','operacao')),
    transporte text NOT NULL DEFAULT 'com5' CHECK (transporte IN ('com5','txt_fechado')),
    porta_serial text NOT NULL DEFAULT 'COM5',
    parametros_serial jsonb NOT NULL DEFAULT '{"baud":9600,"bits":8,"parity":"N","stops":1,"flow":"none"}'::jsonb,
    caminho_txt text NOT NULL DEFAULT 'C:\PrintCobas.Txt',
    token_hash text NOT NULL UNIQUE,
    token_prefixo text NOT NULL,
    ativa boolean NOT NULL DEFAULT true,
    revisao bigint NOT NULL DEFAULT 1,
    ultimo_sinal_em timestamptz,
    estado_estacao text NOT NULL DEFAULT 'sem_sinal',
    detalhe_estacao jsonb NOT NULL DEFAULT '{}'::jsonb,
    criado_por uuid REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT now(),
    revogado_em timestamptz,
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);
CREATE INDEX interface_estacao_org ON labs.interface_estacao(organizacao_id, unidade_id, ativa);

CREATE TABLE labs.interface_mapa (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    estacao_id uuid NOT NULL REFERENCES labs.interface_estacao,
    codigo_equipamento text NOT NULL,
    exame_destino text NOT NULL,
    unidade_esperada text NOT NULL,
    casas_decimais int CHECK (casas_decimais IS NULL OR casas_decimais BETWEEN 0 AND 4),
    flags_admitidas text NOT NULL DEFAULT '',
    ativo boolean NOT NULL DEFAULT true,
    aprovado_por uuid REFERENCES admin.vinculo,
    aprovado_em timestamptz NOT NULL DEFAULT now(),
    UNIQUE (estacao_id, codigo_equipamento)
);

CREATE TABLE labs.interface_evento (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    estacao_id uuid NOT NULL REFERENCES labs.interface_estacao,
    evento_externo_id text NOT NULL,
    recibo_id uuid NOT NULL DEFAULT gen_random_uuid(),
    payload_sha256 text NOT NULL,
    sessao_dia date NOT NULL,
    rodada text NOT NULL DEFAULT 'R1',
    origem text NOT NULL,
    parcial boolean NOT NULL DEFAULT false,
    bruto_texto text NOT NULL,
    bruto_bytes int NOT NULL CHECK (bruto_bytes >= 0),
    conflito boolean NOT NULL DEFAULT false,
    recebido_em timestamptz NOT NULL DEFAULT now(),
    UNIQUE (estacao_id, evento_externo_id)
);
CREATE INDEX interface_evento_sessao ON labs.interface_evento(estacao_id, sessao_dia, recebido_em);

CREATE TABLE labs.interface_ficha (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    estacao_id uuid NOT NULL REFERENCES labs.interface_estacao,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    sessao_dia date NOT NULL,
    rodada text NOT NULL DEFAULT 'R1',
    posicao text NOT NULL,
    sufixo text NOT NULL,
    categoria text NOT NULL CHECK (categoria IN ('paciente','controle_interno','controle_externo','calibracao_cq','desconhecido')),
    status text NOT NULL CHECK (status IN ('pendente','incompleta','ambigua','repeticao','conferida','lancada','divergente')),
    incompleta boolean NOT NULL DEFAULT false,
    ambigua boolean NOT NULL DEFAULT false,
    motivo_retencao text NOT NULL DEFAULT '',
    revisao bigint NOT NULL DEFAULT 1,
    codigo_completo text NOT NULL DEFAULT '',
    atendimento text NOT NULL DEFAULT '',
    amostra text NOT NULL DEFAULT '',
    medicao_escolhida_id uuid,
    lancamento_protocolo text NOT NULL DEFAULT '',
    lancamento_obs text NOT NULL DEFAULT '',
    criado_em timestamptz NOT NULL DEFAULT now(),
    atualizado_em timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);
CREATE INDEX interface_ficha_fila ON labs.interface_ficha(estacao_id, sessao_dia, rodada, posicao, id);

CREATE TABLE labs.interface_medicao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ficha_id uuid NOT NULL REFERENCES labs.interface_ficha,
    evento_id uuid NOT NULL REFERENCES labs.interface_evento,
    codigo text NOT NULL,
    comparador text NOT NULL DEFAULT '',
    valor_literal text NOT NULL,
    unidade text NOT NULL DEFAULT '',
    flag text NOT NULL DEFAULT '',
    carimbo_maquina text NOT NULL DEFAULT '',
    sequencia int NOT NULL,
    bruto_bloco text NOT NULL,
    recebido_em timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX interface_medicao_ficha ON labs.interface_medicao(ficha_id, sequencia, recebido_em);

CREATE TABLE labs.interface_decisao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ficha_id uuid NOT NULL REFERENCES labs.interface_ficha,
    revisao bigint NOT NULL,
    acao text NOT NULL,
    medicao_id uuid REFERENCES labs.interface_medicao,
    codigo_completo text NOT NULL DEFAULT '',
    atendimento text NOT NULL DEFAULT '',
    amostra text NOT NULL DEFAULT '',
    valor_literal text NOT NULL DEFAULT '',
    protocolo text NOT NULL DEFAULT '',
    observacao text NOT NULL DEFAULT '',
    autor_vinculo uuid REFERENCES admin.vinculo,
    autor_email text NOT NULL,
    instante timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX interface_decisao_ficha ON labs.interface_decisao(ficha_id, revisao DESC, instante DESC);

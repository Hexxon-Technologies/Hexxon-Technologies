-- Módulo Recepção & WhatsApp IA (Fase 1): configuração por unidade, grade da manhã,
-- catálogo de preços particular/preparos, chat integrado (coexistência celular + painel),
-- fila de marcações pendentes espelhada no CompuLab, anexos validados e trilha de auditoria.

CREATE TABLE labs.recepcao_config (
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    ia_ativa boolean NOT NULL DEFAULT true,
    modo_whatsapp varchar(20) NOT NULL DEFAULT 'COEXISTENCE'
        CHECK (modo_whatsapp IN ('COEXISTENCE','CLOUD_API','DESATIVADO')),
    expediente_inicio time NOT NULL DEFAULT '07:00',
    expediente_fim time NOT NULL DEFAULT '17:00',
    dias_expediente varchar(20) NOT NULL DEFAULT '1,2,3,4,5,6',
    agenda_inicio time NOT NULL DEFAULT '07:00',
    agenda_fim time NOT NULL DEFAULT '11:30',
    intervalo_minutos int NOT NULL DEFAULT 15 CHECK (intervalo_minutos IN (10,15,20,30,60)),
    vagas_por_horario int NOT NULL DEFAULT 3 CHECK (vagas_por_horario BETWEEN 1 AND 50),
    coleta_domiciliar_ativa boolean NOT NULL DEFAULT true,
    portal_resultados_url varchar(255) NOT NULL DEFAULT '',
    convenios_aceitos text NOT NULL DEFAULT 'Particular, SUS',
    convenios_bloqueados text NOT NULL DEFAULT '',
    mensagem_bloqueio_convenio varchar(500) NOT NULL DEFAULT '',
    mensagem_boas_vindas varchar(500) NOT NULL DEFAULT '',
    pausa_ia_horas int NOT NULL DEFAULT 12 CHECK (pausa_ia_horas BETWEEN 1 AND 72),
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    atualizado_por uuid NOT NULL REFERENCES admin.vinculo,
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (organizacao_id, unidade_id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id),
    CHECK (expediente_inicio < expediente_fim),
    CHECK (agenda_inicio < agenda_fim)
);

CREATE TABLE labs.recepcao_preco_exame (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    codigo varchar(40) NOT NULL DEFAULT '',
    nome varchar(160) NOT NULL CHECK (length(trim(nome)) BETWEEN 1 AND 160),
    sinonimos varchar(300) NOT NULL DEFAULT '',
    preco_centavos bigint NOT NULL CHECK (preco_centavos BETWEEN 0 AND 100000000),
    jejum_horas int CHECK (jejum_horas IS NULL OR jejum_horas BETWEEN 0 AND 48),
    preparo varchar(600) NOT NULL DEFAULT '',
    ativo boolean NOT NULL DEFAULT true,
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    envio uuid NOT NULL UNIQUE,
    criado_por uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);

CREATE UNIQUE INDEX recepcao_preco_exame_nome_ativo_idx
    ON labs.recepcao_preco_exame (organizacao_id, unidade_id, lower(trim(nome)))
    WHERE ativo;

CREATE TABLE labs.recepcao_conversa (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    canal varchar(20) NOT NULL DEFAULT 'WHATSAPP' CHECK (canal IN ('WHATSAPP','SIMULADOR')),
    telefone varchar(30) NOT NULL CHECK (length(trim(telefone)) BETWEEN 8 AND 30),
    contato_nome varchar(160) NOT NULL DEFAULT '',
    modo varchar(24) NOT NULL DEFAULT 'IA_ATIVA'
        CHECK (modo IN ('IA_ATIVA','AGUARDANDO_HUMANO','HUMANO_ATIVO','ENCERRADA')),
    motivo_transferencia varchar(240) NOT NULL DEFAULT '',
    atendente_vinculo_id uuid REFERENCES admin.vinculo,
    nao_lidas int NOT NULL DEFAULT 0 CHECK (nao_lidas >= 0),
    ultima_mensagem_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    ultima_previa varchar(240) NOT NULL DEFAULT '',
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);

CREATE INDEX recepcao_conversa_unidade_idx
    ON labs.recepcao_conversa (organizacao_id, unidade_id, modo, ultima_mensagem_em DESC);

CREATE TABLE labs.recepcao_mensagem (
    id bigserial PRIMARY KEY,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    conversa_id uuid NOT NULL,
    direcao varchar(12) NOT NULL CHECK (direcao IN ('ENTRADA','SAIDA')),
    origem varchar(20) NOT NULL
        CHECK (origem IN ('PACIENTE','IA','HUMANO_PAINEL','HUMANO_CELULAR','SISTEMA')),
    autor_vinculo_id uuid REFERENCES admin.vinculo,
    tipo varchar(20) NOT NULL DEFAULT 'TEXTO' CHECK (tipo IN ('TEXTO','IMAGEM','AUDIO','DOCUMENTO')),
    conteudo text NOT NULL CHECK (length(conteudo) BETWEEN 1 AND 4000),
    wamid varchar(120),
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organizacao_id, unidade_id, conversa_id)
        REFERENCES labs.recepcao_conversa(organizacao_id, unidade_id, id)
);

CREATE UNIQUE INDEX recepcao_mensagem_wamid_idx
    ON labs.recepcao_mensagem (organizacao_id, wamid)
    WHERE wamid IS NOT NULL;

CREATE INDEX recepcao_mensagem_conversa_idx
    ON labs.recepcao_mensagem (organizacao_id, unidade_id, conversa_id, id);

CREATE TABLE labs.recepcao_marcacao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    conversa_id uuid,
    status varchar(24) NOT NULL DEFAULT 'PENDENTE'
        CHECK (status IN ('PENDENTE','AGUARDANDO_COMPLEMENTO','EM_DIGITACAO','LANCADO_COMPULAB','CANCELADO')),
    modalidade varchar(20) NOT NULL CHECK (modalidade IN ('PARTICULAR','CONVENIO','SUS')),
    convenio_nome varchar(120) NOT NULL DEFAULT '',
    carteira_numero varchar(60) NOT NULL DEFAULT '',
    carteira_validade varchar(20) NOT NULL DEFAULT '',
    guia_numero varchar(60) NOT NULL DEFAULT '',
    guia_autorizacao varchar(60) NOT NULL DEFAULT '',
    data_agendada date NOT NULL,
    hora_agendada time NOT NULL,
    coleta_domiciliar boolean NOT NULL DEFAULT false,
    urgente boolean NOT NULL DEFAULT false,
    paciente_nome varchar(160) NOT NULL CHECK (length(trim(paciente_nome)) BETWEEN 1 AND 160),
    nome_social varchar(160) NOT NULL DEFAULT '',
    cpf varchar(20) NOT NULL DEFAULT '',
    data_nascimento date,
    sexo_biologico varchar(12) NOT NULL DEFAULT '' CHECK (sexo_biologico IN ('','M','F')),
    nome_mae varchar(160) NOT NULL DEFAULT '',
    responsavel varchar(160) NOT NULL DEFAULT '',
    rg_numero varchar(40) NOT NULL DEFAULT '',
    rg_emissor varchar(40) NOT NULL DEFAULT '',
    cns varchar(30) NOT NULL DEFAULT '',
    raca_cor varchar(30) NOT NULL DEFAULT '',
    etnia varchar(80) NOT NULL DEFAULT '',
    celular varchar(30) NOT NULL DEFAULT '',
    via_whatsapp boolean NOT NULL DEFAULT true,
    email varchar(254) NOT NULL DEFAULT '',
    enviar_laudo_por varchar(40) NOT NULL DEFAULT 'WHATSAPP',
    cep varchar(12) NOT NULL DEFAULT '',
    endereco varchar(180) NOT NULL DEFAULT '',
    numero varchar(20) NOT NULL DEFAULT '',
    complemento varchar(80) NOT NULL DEFAULT '',
    bairro varchar(100) NOT NULL DEFAULT '',
    cidade varchar(100) NOT NULL DEFAULT '',
    uf varchar(2) NOT NULL DEFAULT '',
    cod_ibge varchar(12) NOT NULL DEFAULT '',
    medico_nome varchar(160) NOT NULL DEFAULT '',
    medico_crm varchar(30) NOT NULL DEFAULT '',
    solicitante varchar(160) NOT NULL DEFAULT '',
    data_requisicao date,
    cid varchar(20) NOT NULL DEFAULT '',
    exames_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    orcamento_estimado_centavos bigint CHECK (orcamento_estimado_centavos IS NULL OR orcamento_estimado_centavos >= 0),
    triagem_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    aceite_lgpd_em timestamptz,
    digitando_por uuid REFERENCES admin.vinculo,
    registro_compulab varchar(40) NOT NULL DEFAULT '',
    lancado_por uuid REFERENCES admin.vinculo,
    lancado_em timestamptz,
    motivo_cancelamento varchar(300) NOT NULL DEFAULT '',
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao >= 1),
    envio uuid NOT NULL UNIQUE,
    criado_por uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (organizacao_id, unidade_id, id),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id),
    FOREIGN KEY (organizacao_id, unidade_id, conversa_id)
        REFERENCES labs.recepcao_conversa(organizacao_id, unidade_id, id)
);

CREATE INDEX recepcao_marcacao_agenda_idx
    ON labs.recepcao_marcacao (organizacao_id, unidade_id, data_agendada, hora_agendada)
    WHERE status <> 'CANCELADO';

CREATE INDEX recepcao_marcacao_status_idx
    ON labs.recepcao_marcacao (organizacao_id, unidade_id, status, criado_em DESC);

CREATE TABLE labs.recepcao_anexo (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    marcacao_id uuid NOT NULL,
    categoria varchar(24) NOT NULL
        CHECK (categoria IN ('REQUISICAO','CARTEIRINHA','CARTAO_SUS','DOCUMENTO','OUTRO')),
    nome varchar(160) NOT NULL,
    tipo varchar(32) NOT NULL CHECK (tipo IN ('image/jpeg','image/png','image/webp')),
    dados bytea NOT NULL CHECK (octet_length(dados) BETWEEN 1 AND 3145728),
    legibilidade varchar(20) NOT NULL DEFAULT 'NAO_AVALIADA'
        CHECK (legibilidade IN ('NAO_AVALIADA','LEGIVEL','DUVIDOSA','ILEGIVEL')),
    criado_por uuid NOT NULL REFERENCES admin.vinculo,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organizacao_id, unidade_id, marcacao_id)
        REFERENCES labs.recepcao_marcacao(organizacao_id, unidade_id, id)
);

CREATE INDEX recepcao_anexo_marcacao_idx
    ON labs.recepcao_anexo (organizacao_id, unidade_id, marcacao_id, criado_em);

CREATE TABLE labs.recepcao_evento (
    id bigserial PRIMARY KEY,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    vinculo_id uuid NOT NULL REFERENCES admin.vinculo,
    entidade varchar(24) NOT NULL CHECK (entidade IN ('marcacao','conversa','preco','config')),
    objeto_id uuid NOT NULL,
    acao varchar(80) NOT NULL,
    revisao bigint,
    nota varchar(300) NOT NULL DEFAULT '',
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);

CREATE INDEX recepcao_evento_org_idx
    ON labs.recepcao_evento (organizacao_id, unidade_id, instante DESC);

-- A trilha geral de auditoria nunca expõe dados pessoais de pacientes, telefones ou imagens.
-- Encadeia sobre labs.auditoria sem sobrescrever fontes adicionadas em V029–V034.
ALTER VIEW labs.auditoria RENAME TO auditoria_antes_recepcao;
CREATE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_antes_recepcao
UNION ALL
SELECT e.organizacao_id,e.unidade_id,e.instante,p.identidade,'recepcao',
       e.acao,e.objeto_id::text,e.revisao,'recepcao_resultados'
FROM labs.recepcao_evento e
JOIN admin.vinculo v ON v.id=e.vinculo_id AND v.organizacao_id=e.organizacao_id
JOIN admin.pessoa p ON p.id=v.pessoa_id;

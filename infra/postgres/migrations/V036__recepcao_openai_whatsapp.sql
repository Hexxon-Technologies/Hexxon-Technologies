-- Fase 2 + Fase 3 do módulo Recepção & WhatsApp IA:
-- 1) Configuração OpenAI + identificação Meta Cloud API / Coexistence por unidade (segredos ficam só em variáveis de ambiente);
-- 2) Rascunho estruturado persistente na conversa + pausa temporal da IA (Coexistence celular + painel);
-- 3) Anexos de rascunho recebidos pelo WhatsApp/simulador com extração JSON de visão computacional;
-- 4) Suporte a marcações e eventos criados automaticamente via webhook/IA sem sessão humana logada.

ALTER TABLE labs.recepcao_config
    ADD COLUMN whatsapp_phone_number_id varchar(64) NOT NULL DEFAULT '',
    ADD COLUMN whatsapp_waba_id varchar(64) NOT NULL DEFAULT '',
    ADD COLUMN whatsapp_numero_exibicao varchar(30) NOT NULL DEFAULT '',
    ADD COLUMN whatsapp_verificado boolean NOT NULL DEFAULT false,
    ADD COLUMN openai_modelo_chat varchar(64) NOT NULL DEFAULT 'gpt-4.1-mini',
    ADD COLUMN openai_modelo_visao varchar(64) NOT NULL DEFAULT 'gpt-4.1',
    ADD COLUMN openai_modelo_audio varchar(64) NOT NULL DEFAULT 'gpt-4o-mini-transcribe';

CREATE UNIQUE INDEX recepcao_config_phone_id_idx
    ON labs.recepcao_config (whatsapp_phone_number_id)
    WHERE whatsapp_phone_number_id <> '';

ALTER TABLE labs.recepcao_conversa
    ADD COLUMN rascunho_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN marcacao_id uuid,
    ADD COLUMN pausada_ate timestamptz;

CREATE UNIQUE INDEX recepcao_conversa_whatsapp_tel_ativa_idx
    ON labs.recepcao_conversa (organizacao_id, unidade_id, telefone)
    WHERE canal = 'WHATSAPP' AND modo <> 'ENCERRADA';

ALTER TABLE labs.recepcao_marcacao
    ALTER COLUMN criado_por DROP NOT NULL;

ALTER TABLE labs.recepcao_anexo
    ALTER COLUMN criado_por DROP NOT NULL;

ALTER TABLE labs.recepcao_evento
    ALTER COLUMN vinculo_id DROP NOT NULL;

CREATE TABLE labs.recepcao_anexo_rascunho (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    conversa_id uuid NOT NULL,
    categoria varchar(24) NOT NULL DEFAULT 'REQUISICAO'
        CHECK (categoria IN ('REQUISICAO','CARTEIRINHA','CARTAO_SUS','DOCUMENTO','OUTRO')),
    nome varchar(160) NOT NULL,
    tipo varchar(32) NOT NULL CHECK (tipo IN ('image/jpeg','image/png','image/webp')),
    dados bytea NOT NULL CHECK (octet_length(dados) BETWEEN 1 AND 3145728),
    legibilidade varchar(20) NOT NULL DEFAULT 'NAO_AVALIADA'
        CHECK (legibilidade IN ('NAO_AVALIADA','LEGIVEL','DUVIDOSA','ILEGIVEL')),
    extracao_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    wamid varchar(120),
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organizacao_id, unidade_id, conversa_id)
        REFERENCES labs.recepcao_conversa(organizacao_id, unidade_id, id)
);

CREATE INDEX recepcao_anexo_rascunho_conversa_idx
    ON labs.recepcao_anexo_rascunho (organizacao_id, unidade_id, conversa_id, criado_em);

-- Medição de uso e custo estimado de IA por instituição e canal (sem PII de pacientes).
CREATE TABLE labs.recepcao_ia_consumo (
    id bigserial PRIMARY KEY,
    organizacao_id uuid NOT NULL,
    unidade_id uuid NOT NULL,
    canal varchar(40) NOT NULL
        CHECK (canal IN ('recepcao_whatsapp_chat','recepcao_whatsapp_visao','recepcao_whatsapp_audio')),
    provedor varchar(24) NOT NULL DEFAULT 'openai',
    modelo varchar(64) NOT NULL,
    tokens_entrada int NOT NULL DEFAULT 0 CHECK (tokens_entrada >= 0),
    tokens_saida int NOT NULL DEFAULT 0 CHECK (tokens_saida >= 0),
    duracao_segundos int NOT NULL DEFAULT 0 CHECK (duracao_segundos >= 0),
    custo_estimado_microusd bigint NOT NULL DEFAULT 0 CHECK (custo_estimado_microusd >= 0),
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organizacao_id, unidade_id) REFERENCES admin.unidade(organizacao_id, id)
);

CREATE INDEX recepcao_ia_consumo_org_idx
    ON labs.recepcao_ia_consumo (organizacao_id, canal, instante DESC);

-- Atualiza labs.auditoria para aceitar eventos automáticos do webhook/IA (vinculo_id IS NULL) sem expor PII.
ALTER VIEW labs.auditoria RENAME TO auditoria_antes_v036;
CREATE VIEW labs.auditoria AS
SELECT * FROM labs.auditoria_antes_v036 WHERE fonte <> 'recepcao'
UNION ALL
SELECT e.organizacao_id,e.unidade_id,e.instante,coalesce(p.identidade,'whatsapp-ia'),
       'recepcao',e.acao,e.objeto_id::text,e.revisao,'recepcao_resultados'
FROM labs.recepcao_evento e
LEFT JOIN admin.vinculo v ON v.id=e.vinculo_id AND v.organizacao_id=e.organizacao_id
LEFT JOIN admin.pessoa p ON p.id=v.pessoa_id;

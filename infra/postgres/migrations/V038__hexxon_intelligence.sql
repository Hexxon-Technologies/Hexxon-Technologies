-- A configuração pertence à assinatura. Uma nova contratação exige outra ativação.
CREATE TABLE admin.intelligence (
    organizacao_id uuid PRIMARY KEY REFERENCES admin.organizacao,
    assinatura_id uuid NOT NULL,
    ativa boolean NOT NULL, equipe boolean NOT NULL, recepcao boolean NOT NULL,
    limite bigint NOT NULL CHECK(limite BETWEEN 10000 AND 1000000000000),
    cambio numeric(10,4) CHECK(cambio > 0), data_cambio date,
    remetente text NOT NULL DEFAULT '',
    segredo bytea NOT NULL, versao bigint NOT NULL, revisao bigint NOT NULL,
    FOREIGN KEY (organizacao_id,assinatura_id) REFERENCES admin.assinatura(organizacao_id,id),
    CHECK(NOT ativa OR equipe OR recepcao)
);

CREATE TABLE admin.intelligence_uso (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao, unidade_id uuid,
    instante timestamptz NOT NULL DEFAULT clock_timestamp(),
    canal text NOT NULL, operacao text NOT NULL, modelo text NOT NULL,
    estado text NOT NULL CHECK(estado IN ('RESERVADO','CONCLUIDO','INCERTO','ERRO','LEGADO','LIMITE')),
    reserva bigint NOT NULL DEFAULT 0 CHECK(reserva>=0), custo bigint NOT NULL DEFAULT 0 CHECK(custo>=0),
    entrada int NOT NULL DEFAULT 0, saida int NOT NULL DEFAULT 0,
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);
CREATE INDEX intelligence_uso_mes ON admin.intelligence_uso(organizacao_id,instante DESC);
INSERT INTO admin.intelligence_uso(organizacao_id,unidade_id,instante,canal,operacao,modelo,estado,custo,entrada,saida)
SELECT organizacao_id,unidade_id,instante,'RECEPCAO',canal,modelo,'LEGADO',custo_estimado_microusd,tokens_entrada,tokens_saida
FROM labs.recepcao_ia_consumo;

CREATE TABLE admin.intelligence_revisao (
    organizacao_id uuid REFERENCES admin.organizacao, competencia date NOT NULL,
    operador uuid NOT NULL REFERENCES admin.operador, prazo date NOT NULL,
    concluida_em timestamptz, PRIMARY KEY(organizacao_id,competencia)
);

-- Identidade profissional verificada separadamente. Não copiar contatos de pacientes.
CREATE TABLE labs.intelligence_contato (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), organizacao_id uuid NOT NULL, unidade_id uuid NOT NULL,
    crm text NOT NULL, nome text NOT NULL, email text NOT NULL, permitido boolean NOT NULL,
    revisao bigint NOT NULL DEFAULT 1, verificado_por uuid NOT NULL REFERENCES admin.vinculo,
    verificado_em timestamptz NOT NULL DEFAULT now(),
    UNIQUE(organizacao_id,unidade_id,crm), UNIQUE(organizacao_id,unidade_id,id),
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id)
);
CREATE TABLE labs.intelligence_plano (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), organizacao_id uuid NOT NULL, unidade_id uuid NOT NULL,
    contato uuid NOT NULL, revisao_contato bigint NOT NULL, ultima date NOT NULL, anteriores int NOT NULL,
    estado text NOT NULL DEFAULT 'REVISAO' CHECK(estado IN
      ('REVISAO','DISPENSADO','FILA','ENVIANDO','ACEITO','INCERTO','ERRO','BLOQUEADO','RETORNO','ENCERRADO')),
    criado_em timestamptz NOT NULL DEFAULT now(), atualizado_em timestamptz NOT NULL DEFAULT now(),
    autor uuid REFERENCES admin.vinculo, assunto text, corpo text, destinatario text, remetente text,
    protocolo text, acompanhar date, politica bigint,
    UNIQUE(contato,ultima),
    FOREIGN KEY (organizacao_id,unidade_id,contato) REFERENCES labs.intelligence_contato(organizacao_id,unidade_id,id)
);
CREATE INDEX intelligence_fila ON labs.intelligence_plano(estado,atualizado_em);
CREATE TABLE labs.intelligence_evento (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), plano uuid NOT NULL REFERENCES labs.intelligence_plano,
    autor uuid REFERENCES admin.vinculo, estado text NOT NULL, instante timestamptz NOT NULL DEFAULT now()
);
CREATE FUNCTION labs.intelligence_registrar() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO labs.intelligence_evento(plano,autor,estado) VALUES (NEW.id,NEW.autor,NEW.estado);
    RETURN NEW;
END $$;
CREATE TRIGGER intelligence_registrar AFTER INSERT OR UPDATE OF estado ON labs.intelligence_plano
FOR EACH ROW EXECUTE FUNCTION labs.intelligence_registrar();
-- Somente lançamentos identificados. O gestor deve confirmar a cobertura antes de cada envio.
CREATE VIEW labs.intelligence_frequencia AS
SELECT c.id,c.organizacao_id,c.unidade_id,c.revisao, max(m.data_requisicao) ultima,
       count(DISTINCT m.registro_compulab)::int anteriores
FROM labs.intelligence_contato c JOIN labs.recepcao_marcacao m
 ON m.organizacao_id=c.organizacao_id AND m.unidade_id=c.unidade_id
 AND upper(regexp_replace(m.medico_crm,'[^a-zA-Z0-9]','','g'))=c.crm
WHERE c.permitido AND m.status='LANCADO_COMPULAB' AND m.registro_compulab<>''
 AND m.data_requisicao BETWEEN current_date-83 AND current_date
GROUP BY c.id
HAVING max(m.data_requisicao)<=current_date-42
   AND count(DISTINCT (current_date-m.data_requisicao)/7)>=4
   AND count(DISTINCT m.registro_compulab)>=4
   AND count(DISTINCT lower(btrim(m.medico_nome)))=1
   AND min(lower(btrim(m.medico_nome)))=lower(btrim(c.nome));

-- Expansão aditiva. As séries antigas permanecem identificáveis sem inferir frascos por nível.
CREATE TABLE labs.cq_material (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), organizacao_id uuid NOT NULL, unidade_id uuid NOT NULL,
 nome text NOT NULL, fabricante text NOT NULL, lote text NOT NULL, validade date NOT NULL,
 maquina uuid REFERENCES labs.interfaceamento_maquina, equipamento text NOT NULL,
 canal smallint CHECK (canal IN (1,2)), inicio date NOT NULL, fim date,
 autor uuid NOT NULL REFERENCES admin.vinculo, criado_em timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY (organizacao_id,unidade_id) REFERENCES admin.unidade(organizacao_id,id),
 CHECK ((maquina IS NULL)=(canal IS NULL)), CHECK(fim>=inicio), UNIQUE(organizacao_id,unidade_id,id)
);
CREATE UNIQUE INDEX cq_canal_atual ON labs.cq_material(maquina,canal) WHERE fim IS NULL;
CREATE TABLE labs.cq_codigo (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), exame uuid NOT NULL REFERENCES labs.cq_exame,
 maquina uuid NOT NULL REFERENCES labs.interfaceamento_maquina, codigo text NOT NULL,
 inicio date NOT NULL, fim date, autor uuid NOT NULL REFERENCES admin.vinculo,
 criado_em timestamptz NOT NULL DEFAULT now(), CHECK(fim>=inicio)
);
CREATE UNIQUE INDEX cq_codigo_ativo ON labs.cq_codigo(maquina,upper(btrim(codigo))) WHERE fim IS NULL;
CREATE UNIQUE INDEX cq_codigo_exame ON labs.cq_codigo(maquina,exame) WHERE fim IS NULL;

ALTER TABLE labs.cq_referencia ALTER COLUMN fim DROP NOT NULL,
 ADD COLUMN material_id uuid, ADD COLUMN anterior uuid REFERENCES labs.cq_referencia,
 ADD COLUMN motivo_versao text,
 ADD FOREIGN KEY (organizacao_id,unidade_id,material_id) REFERENCES labs.cq_material(organizacao_id,unidade_id,id),
 ADD CHECK (material_id IS NOT NULL OR fim IS NOT NULL),
 ADD CHECK (material_id IS NULL OR (area='bioquimica' AND modo='desvio' AND dp>0 AND alvo IS NOT NULL));
DROP INDEX labs.cq_serie;
CREATE UNIQUE INDEX cq_serie ON labs.cq_referencia
 (unidade_id,area,lower(nome),lower(lote),lower(nivel),lower(equipamento),inicio) WHERE material_id IS NULL;
CREATE UNIQUE INDEX cq_versao ON labs.cq_referencia(material_id,exame_id,inicio);
ALTER TABLE labs.cq_leitura ADD COLUMN cv_limite numeric CHECK(cv_limite>=0),
 ADD COLUMN repeticao text, ADD COLUMN origem_caso uuid;
CREATE TABLE labs.cq_acao_dia (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), referencia uuid NOT NULL REFERENCES labs.cq_referencia,
 data date NOT NULL, leitura uuid, revisao integer, tipo text NOT NULL, descricao text NOT NULL,
 autor uuid NOT NULL REFERENCES admin.vinculo, instante timestamptz NOT NULL DEFAULT clock_timestamp(),
 FOREIGN KEY(leitura,revisao) REFERENCES labs.cq_leitura(id,revisao),
 CHECK((leitura IS NULL)=(revisao IS NULL))
);
CREATE INDEX cq_acao_dias_dia ON labs.cq_acao_dia(referencia,data);
ALTER TABLE labs.interfaceamento_resultado ADD COLUMN bloco integer NOT NULL DEFAULT 0,
 ADD COLUMN intermediario boolean NOT NULL DEFAULT false;
ALTER TABLE labs.interfaceamento_txt ADD COLUMN fonte_cq text;
CREATE UNIQUE INDEX cq_fonte_unica ON labs.interfaceamento_txt(maquina_id,data_rotina,fonte_cq);
ALTER TABLE labs.interfaceamento_resultado ADD COLUMN posicao text,
 ADD COLUMN complementado_por uuid REFERENCES labs.interfaceamento_resultado;
CREATE INDEX cq_intermediarios ON labs.interfaceamento_resultado(maquina_id,data_rotina,identificador,exame_codigo)
 WHERE tipo='CQ' AND intermediario AND status='PENDENTE';

-- Preserva o limite informado no registro de origem quando difere do padrão da referência.
-- Não modificar os sinais, autores, carimbos de tempo ou IDs já registrados.
UPDATE labs.cq_leitura l SET cv_limite=(o.original->>'cv_limit')::numeric
 FROM labs.cq_leitura_labbio o JOIN labs.cq_referencia r
 ON r.organizacao_id=o.organizacao_id AND r.unidade_id=o.unidade_id AND r.area='bioquimica'
 WHERE l.id=o.leitura_id AND l.referencia=r.id AND l.cv_limite IS NULL
 AND (o.original->>'cv_limit') ~ '^[0-9]{1,10}([.][0-9]{1,8})?$';

-- Resultados retidos do mesmo bloco continuam associados à escolha já confirmada.
ALTER TABLE labs.interfaceamento_resultado
 ADD COLUMN material_escolhido uuid REFERENCES labs.cq_material,
 ADD COLUMN dia_escolhido date,
 ADD CHECK ((material_escolhido IS NULL)=(dia_escolhido IS NULL));

-- Encerramento assistido de intermediários divergentes ou sem complemento.
ALTER TABLE labs.interfaceamento_resultado
 ADD COLUMN revisado_por uuid REFERENCES admin.vinculo,
 ADD COLUMN revisado_em timestamptz,
 ADD COLUMN justificativa_parcial text;

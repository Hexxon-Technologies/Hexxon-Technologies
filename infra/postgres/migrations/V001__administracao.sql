-- Administração comercial. Nenhuma tabela de pacientes ou resultados.
CREATE SCHEMA admin;
SET search_path = admin, public;
CREATE TABLE organizacao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    nome text NOT NULL CHECK (btrim(nome) <> ''),
    endereco text NOT NULL UNIQUE CHECK (endereco ~ '^[a-z0-9]([a-z0-9-]{0,37}[a-z0-9])?$'
        AND endereco NOT IN ('admin','www','app','api','labs')),
    tipo text NOT NULL CHECK (tipo IN ('empresa','autonomo')),
    revisao bigint NOT NULL DEFAULT 1 CHECK (revisao > 0)
);
CREATE TABLE unidade (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    nome text NOT NULL,
    UNIQUE (organizacao_id,id),
    UNIQUE (organizacao_id,nome)
);
CREATE TABLE pessoa (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    identidade text NOT NULL UNIQUE
);
CREATE TABLE vinculo (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    pessoa_id uuid NOT NULL REFERENCES pessoa,
    unidade_id uuid,
    papel text NOT NULL CHECK (papel IN ('administrador','recepcao','tecnico','financeiro')),
    ativo boolean NOT NULL DEFAULT true,
    FOREIGN KEY (organizacao_id,unidade_id) REFERENCES unidade(organizacao_id,id),
    UNIQUE NULLS NOT DISTINCT (organizacao_id,pessoa_id,unidade_id,papel)
);
CREATE TABLE marca (
    organizacao_id uuid PRIMARY KEY REFERENCES organizacao,
    titulo text NOT NULL,
    cor text NOT NULL CHECK (cor ~ '^#[0-9A-Fa-f]{6}$')
);
CREATE TABLE dominio (
    nome text PRIMARY KEY CHECK (nome=lower(nome) AND btrim(nome)<>''),
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    finalidade text NOT NULL CHECK (finalidade IN ('interno','publico')),
    verificado_em timestamptz
);
CREATE TABLE produto (
    codigo text PRIMARY KEY,
    disponivel boolean NOT NULL DEFAULT false
);
CREATE TABLE assinatura (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    plano text NOT NULL CHECK (plano IN ('mensalidade','parceria','teste')),
    situacao text NOT NULL CHECK (situacao IN ('pendente','vigente','pausada','encerrada')),
    mensalidade_centavos bigint NOT NULL CHECK (mensalidade_centavos >= 0),
    CHECK ((plano='mensalidade') = (mensalidade_centavos>0)),
    UNIQUE (organizacao_id,id)
);
CREATE UNIQUE INDEX uma_assinatura_aberta ON assinatura(organizacao_id) WHERE situacao <> 'encerrada';
CREATE TABLE produto_contratado (
    organizacao_id uuid NOT NULL,
    assinatura_id uuid NOT NULL,
    produto text NOT NULL REFERENCES produto,
    FOREIGN KEY (organizacao_id,assinatura_id) REFERENCES assinatura(organizacao_id,id),
    PRIMARY KEY (organizacao_id,assinatura_id,produto)
);
CREATE TABLE implantacao (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL,
    assinatura_id uuid NOT NULL,
    produto text NOT NULL,
    pedido_externo uuid NOT NULL UNIQUE,
    origem text NOT NULL CHECK (origem IN ('nova','existente')),
    situacao text NOT NULL CHECK (situacao IN ('pendente','em_preparacao','ativa','falha')),
    FOREIGN KEY (organizacao_id,assinatura_id,produto) REFERENCES produto_contratado,
    UNIQUE (organizacao_id,assinatura_id,produto)
);
CREATE TABLE projeto_avulso (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    tipo text NOT NULL CHECK (tipo IN ('site','software')),
    criacao_centavos bigint NOT NULL CHECK (criacao_centavos>=0),
    manutencao_centavos bigint NOT NULL CHECK (manutencao_centavos>=0),
    manutencao_ativa boolean NOT NULL DEFAULT false
);
CREATE TABLE evento (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organizacao_id uuid NOT NULL REFERENCES organizacao,
    autor text NOT NULL,
    acao text NOT NULL,
    instante timestamptz NOT NULL DEFAULT now()
);
CREATE VIEW painel AS
 SELECT o.nome,o.endereco,coalesce(a.situacao,'avulso') AS situacao,
   (CASE WHEN a.situacao='vigente' THEN a.mensalidade_centavos ELSE 0 END +
    COALESCE((SELECT sum(p.manutencao_centavos) FROM projeto_avulso p
      WHERE p.organizacao_id=o.id AND p.manutencao_ativa),0))::bigint AS mensalidade_centavos
 FROM organizacao o LEFT JOIN assinatura a ON a.organizacao_id=o.id AND a.situacao<>'encerrada';

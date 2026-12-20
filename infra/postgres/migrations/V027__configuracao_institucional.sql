-- ACC-03: Configuração institucional multiempresa e destinatários de relatórios (Hexxon App + Hexxon Labs + PDFs).

CREATE TABLE admin.configuracao_institucional (
    organizacao_id uuid PRIMARY KEY REFERENCES admin.organizacao(id),
    razao_social varchar(200) NOT NULL DEFAULT '',
    cnpj varchar(30) NOT NULL DEFAULT '',
    cnes varchar(30) NOT NULL DEFAULT '',
    responsavel_tecnico varchar(160) NOT NULL DEFAULT '',
    registro_conselho varchar(60) NOT NULL DEFAULT '',
    endereco varchar(300) NOT NULL DEFAULT '',
    cidade_uf varchar(120) NOT NULL DEFAULT '',
    telefone varchar(50) NOT NULL DEFAULT '',
    email varchar(200) NOT NULL DEFAULT '',
    rodape_documentos varchar(300) NOT NULL DEFAULT '',
    destinatarios jsonb NOT NULL DEFAULT '[]'::jsonb
        CHECK (jsonb_typeof(destinatarios) = 'array' AND jsonb_array_length(destinatarios) <= 30),
    revisao integer NOT NULL DEFAULT 1 CHECK (revisao > 0),
    atualizado_em timestamptz NOT NULL DEFAULT now(),
    atualizado_por text NOT NULL DEFAULT ''
);

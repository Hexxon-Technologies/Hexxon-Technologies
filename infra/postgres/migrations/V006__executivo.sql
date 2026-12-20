CREATE TABLE admin.preferencia_painel (
    id smallint PRIMARY KEY CHECK (id=1),
    pagina integer NOT NULL CHECK (pagina IN (5,10,25,50)),
    compacto boolean NOT NULL,
    revisao bigint NOT NULL DEFAULT 1,
    atualizado_por uuid REFERENCES admin.operador,
    atualizado_em timestamptz NOT NULL DEFAULT now()
);
INSERT INTO admin.preferencia_painel(id,pagina,compacto) VALUES(1,10,false);

CREATE TABLE admin.leitura_evento (
    operador_id uuid NOT NULL REFERENCES admin.operador,
    evento_id bigint NOT NULL REFERENCES admin.evento,
    lido_em timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (operador_id,evento_id)
);
CREATE INDEX evento_recente ON admin.evento(instante DESC,id DESC);

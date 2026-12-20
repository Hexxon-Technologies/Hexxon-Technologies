-- Gestão completa de organizações contratantes (edição, identidade visual Nível B,
-- unidades, funcionários vinculados, módulos e matriz de permissões).
SET search_path = admin, public;

ALTER TABLE admin.organizacao
    ADD COLUMN documento text CHECK (documento IS NULL OR (btrim(documento) <> '' AND length(documento) <= 32)),
    ADD COLUMN contato_email text CHECK (contato_email IS NULL OR (contato_email = lower(contato_email) AND length(contato_email) <= 254)),
    ADD COLUMN observacoes text NOT NULL DEFAULT '' CHECK (length(observacoes) <= 500);

CREATE TABLE admin.identidade_visual (
    organizacao_id uuid PRIMARY KEY REFERENCES admin.organizacao,
    cor_secundaria text NOT NULL DEFAULT '#39205c' CHECK (cor_secundaria ~ '^#[0-9a-fA-F]{6}$'),
    tema text NOT NULL DEFAULT 'claro' CHECK (tema IN ('claro','escuro')),
    sigla text NOT NULL DEFAULT '' CHECK (length(sigla) <= 3),
    subtitulo text NOT NULL DEFAULT '' CHECK (length(subtitulo) <= 120),
    portal_resultados boolean NOT NULL DEFAULT true
);

INSERT INTO admin.identidade_visual (organizacao_id, cor_secundaria)
SELECT organizacao_id, cor FROM admin.marca
ON CONFLICT (organizacao_id) DO NOTHING;

CREATE UNIQUE INDEX dominio_publico_unico ON admin.dominio(organizacao_id) WHERE finalidade = 'publico';

CREATE FUNCTION admin.proteger_dominio_interno() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.finalidade = 'interno' THEN
        RAISE EXCEPTION 'Domínio interno da organização é imutável';
    END IF;
    IF TG_OP = 'UPDATE' AND (NEW.finalidade <> 'publico' OR NEW.organizacao_id <> OLD.organizacao_id) THEN
        RAISE EXCEPTION 'Vínculo de domínio público inválido';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;

CREATE TRIGGER dominio_interno_imutavel
    BEFORE UPDATE OR DELETE ON admin.dominio
    FOR EACH ROW EXECUTE FUNCTION admin.proteger_dominio_interno();

ALTER TABLE admin.unidade
    ADD COLUMN cidade text NOT NULL DEFAULT '' CHECK (length(cidade) <= 100),
    ADD COLUMN principal boolean NOT NULL DEFAULT false,
    ADD COLUMN ativa boolean NOT NULL DEFAULT true,
    ADD CHECK (btrim(nome) <> '' AND length(nome) <= 100);

UPDATE admin.unidade u SET principal = true
WHERE u.id = (
    SELECT u2.id FROM admin.unidade u2
    WHERE u2.organizacao_id = u.organizacao_id
    ORDER BY u2.nome, u2.id LIMIT 1
);

CREATE UNIQUE INDEX unidade_principal_unica ON admin.unidade(organizacao_id) WHERE principal;

CREATE FUNCTION admin.definir_unidade_principal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT NEW.principal AND NOT EXISTS (
        SELECT 1 FROM admin.unidade WHERE organizacao_id = NEW.organizacao_id
    ) THEN
        NEW.principal := true;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER unidade_primeira_principal
    BEFORE INSERT ON admin.unidade
    FOR EACH ROW EXECUTE FUNCTION admin.definir_unidade_principal();

ALTER TABLE admin.vinculo
    ADD COLUMN cargo text NOT NULL DEFAULT '' CHECK (length(cargo) <= 100),
    ADD COLUMN convite text NOT NULL DEFAULT 'aceito' CHECK (convite IN ('pendente','aceito','revogado')),
    ADD COLUMN criado_em timestamptz NOT NULL DEFAULT now(),
    ADD CHECK (NOT (convite = 'revogado' AND ativo));

CREATE TABLE admin.modulo_organizacao (
    organizacao_id uuid NOT NULL,
    assinatura_id uuid NOT NULL,
    produto text NOT NULL,
    modulo text NOT NULL CHECK (modulo IN (
        'controle_qualidade',
        'estoque_reagentes',
        'manutencao_temperaturas',
        'integracao_cobas',
        'recepcao_resultados',
        'financeiro_ia'
    )),
    habilitado boolean NOT NULL DEFAULT true,
    atualizado_em timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (organizacao_id, assinatura_id, produto, modulo),
    FOREIGN KEY (organizacao_id, assinatura_id, produto)
        REFERENCES admin.produto_contratado(organizacao_id, assinatura_id, produto)
);

CREATE TABLE admin.permissao_organizacao (
    organizacao_id uuid NOT NULL REFERENCES admin.organizacao,
    papel text NOT NULL CHECK (papel IN ('administrador','tecnico','recepcao','financeiro')),
    permissao text NOT NULL CHECK (permissao IN (
        'gerir_equipe_unidades',
        'configurar_marca_dominios',
        'operar_qualidade_estoque',
        'conferir_liberar_resultados',
        'lancar_atendimento_recepcao',
        'consultar_financeiro_faturamento'
    )),
    permitido boolean NOT NULL,
    PRIMARY KEY (organizacao_id, papel, permissao),
    CHECK (NOT (papel = 'administrador' AND permissao = 'gerir_equipe_unidades' AND NOT permitido))
);

CREATE OR REPLACE VIEW admin.resumo_empresa AS
SELECT o.id, o.nome, o.endereco, o.tipo, p.situacao, p.mensalidade_centavos,
       m.cor, dono.unidade, dono.responsavel, a.plano, i.situacao AS implantacao,
       coalesce(a.mensalidade_centavos,0) AS valor_plano_centavos,
       i.id IS NOT NULL AS labs,
       servico.tipo AS projeto, coalesce(servico.criacao_centavos,0) AS criacao_centavos,
       coalesce(servico.manutencao_centavos,0) AS manutencao_centavos
FROM admin.organizacao o
JOIN admin.painel p USING (endereco)
LEFT JOIN admin.marca m ON m.organizacao_id=o.id
LEFT JOIN admin.assinatura a ON a.organizacao_id=o.id AND a.situacao<>'encerrada'
LEFT JOIN admin.implantacao i ON i.assinatura_id=a.id AND i.produto='labs'
LEFT JOIN LATERAL (
    SELECT coalesce(u.nome, (
        SELECT up.nome FROM admin.unidade up
        WHERE up.organizacao_id=o.id AND up.ativa
        ORDER BY up.principal DESC, up.nome LIMIT 1
    )) AS unidade, coalesce(res.nome, res.identidade) AS responsavel
    FROM admin.vinculo v
    JOIN admin.pessoa res ON res.id=v.pessoa_id
    LEFT JOIN admin.unidade u ON u.id=v.unidade_id
    WHERE v.organizacao_id=o.id AND v.papel='administrador' AND v.ativo
    ORDER BY (u.principal IS TRUE) DESC, (v.unidade_id IS NOT NULL) DESC, v.id LIMIT 1
) dono ON true
LEFT JOIN LATERAL (
    SELECT s.tipo, s.criacao_centavos, s.manutencao_centavos
    FROM admin.projeto_avulso s
    WHERE s.organizacao_id=o.id
    ORDER BY s.id LIMIT 1
) servico ON true;

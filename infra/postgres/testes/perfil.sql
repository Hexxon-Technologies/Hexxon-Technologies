GRANT USAGE ON SCHEMA admin TO hx_cadastro;
GRANT SELECT ON admin.resumo_empresa,admin.painel,admin.pedido_cadastro,admin.organizacao,
    admin.marca,admin.identidade_visual,admin.dominio,admin.unidade,
    admin.pessoa,admin.vinculo,admin.produto,admin.assinatura,
    admin.produto_contratado,admin.implantacao,admin.modulo_organizacao,
    admin.projeto_avulso,admin.permissao_organizacao,admin.evento TO hx_cadastro;
GRANT INSERT ON admin.pedido_cadastro,admin.organizacao,admin.unidade,admin.pessoa,
    admin.vinculo,admin.marca,admin.identidade_visual,admin.dominio,admin.assinatura,
    admin.produto_contratado,admin.implantacao,admin.modulo_organizacao,
    admin.projeto_avulso,admin.permissao_organizacao,admin.evento TO hx_cadastro;
GRANT UPDATE (nome,tipo,documento,contato_email,observacoes,revisao) ON admin.organizacao TO hx_cadastro;
GRANT UPDATE (titulo,cor) ON admin.marca TO hx_cadastro;
GRANT UPDATE (cor_secundaria,tema,sigla,subtitulo,portal_resultados) ON admin.identidade_visual TO hx_cadastro;
GRANT UPDATE (nome,verificado_em) ON admin.dominio TO hx_cadastro;
GRANT DELETE ON admin.dominio TO hx_cadastro;
GRANT UPDATE (nome,cidade,principal,ativa) ON admin.unidade TO hx_cadastro;
GRANT UPDATE (nome) ON admin.pessoa TO hx_cadastro;
GRANT UPDATE (unidade_id,papel,cargo,ativo,convite) ON admin.vinculo TO hx_cadastro;
GRANT UPDATE (plano,situacao,mensalidade_centavos) ON admin.assinatura TO hx_cadastro;
GRANT UPDATE (situacao) ON admin.implantacao TO hx_cadastro;
GRANT UPDATE (habilitado,atualizado_em) ON admin.modulo_organizacao TO hx_cadastro;
GRANT UPDATE (tipo,criacao_centavos,manutencao_centavos,manutencao_ativa) ON admin.projeto_avulso TO hx_cadastro;
GRANT UPDATE (permitido) ON admin.permissao_organizacao TO hx_cadastro;
GRANT SELECT, INSERT ON admin.operador,admin.historico_acesso TO hx_cadastro;
GRANT UPDATE (perfil,ativo,senha_hash,temporaria_ate,versao) ON admin.operador TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE (senha_hash, versao) ON admin.conta_cliente TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE, DELETE ON admin.recuperacao_cliente TO hx_cadastro;
GRANT SELECT, INSERT, DELETE ON admin.convite_cliente TO hx_cadastro;
GRANT UPDATE (resumo,expira_em) ON admin.convite_cliente TO hx_cadastro;
GRANT UPDATE (portal_aceito_em) ON admin.vinculo TO hx_cadastro;
GRANT SELECT, INSERT ON admin.leitura_evento TO hx_cadastro;
GRANT SELECT ON admin.preferencia_painel TO hx_cadastro;
GRANT UPDATE (pagina,compacto,revisao,atualizado_por,atualizado_em) ON admin.preferencia_painel TO hx_cadastro;
GRANT USAGE ON SCHEMA labs TO hx_cadastro;
GRANT SELECT, INSERT ON labs.registro, labs.movimento TO hx_cadastro;
GRANT UPDATE (prazo,saldo,revisao,encerrado,nome,codigo,em_uso,fabricante,categoria,
    temperatura,localizacao,fornecedor,recebimento,abertura) ON labs.registro TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_referencia, labs.cq_leitura, labs.cq_comparativo TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_sedimento, labs.cq_relatorio TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_evento TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_exame TO hx_cadastro;
GRANT UPDATE (ativo,revisao,vinculo_id,atualizado_em) ON labs.cq_exame TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_importacao TO hx_cadastro;
GRANT SELECT ON labs.historico_estoque, labs.pendencias_estoque TO hx_cadastro;
GRANT SELECT, INSERT ON labs.conciliacao_estoque TO hx_cadastro;
GRANT UPDATE (modelo,serie,manutencao_tipo,manutencao_tecnico,manutencao_data,manutencao_anulada) ON labs.registro TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE ON labs.temperatura_ponto, labs.temperatura_medicao TO hx_cadastro;
GRANT SELECT, INSERT ON labs.temperatura_evento TO hx_cadastro;
GRANT USAGE, SELECT ON SEQUENCE labs.temperatura_evento_id_seq TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE ON admin.configuracao_institucional TO hx_cadastro;
GRANT SELECT, INSERT ON labs.relatorio_v2, labs.relatorio_v2_evento TO hx_cadastro;
GRANT UPDATE (etiqueta, estado, revisao) ON labs.relatorio_v2 TO hx_cadastro;
GRANT SELECT ON labs.auditoria, labs.cq_fila TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_decisao TO hx_cadastro;
GRANT SELECT, INSERT ON labs.assistencia_evento TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE ON labs.recepcao_config, labs.recepcao_preco_exame, labs.recepcao_conversa, labs.recepcao_marcacao TO hx_cadastro;
GRANT SELECT, INSERT ON labs.recepcao_mensagem, labs.recepcao_anexo, labs.recepcao_anexo_rascunho, labs.recepcao_ia_consumo, labs.recepcao_evento TO hx_cadastro;
GRANT USAGE, SELECT ON SEQUENCE labs.recepcao_mensagem_id_seq, labs.recepcao_ia_consumo_id_seq, labs.recepcao_evento_id_seq TO hx_cadastro;
GRANT SELECT,INSERT,UPDATE ON admin.intelligence,admin.intelligence_uso,admin.intelligence_revisao,
    labs.intelligence_contato,labs.intelligence_plano TO hx_cadastro;
GRANT SELECT,INSERT ON labs.intelligence_evento TO hx_cadastro;
GRANT SELECT ON labs.intelligence_frequencia TO hx_cadastro;
GRANT SELECT,INSERT,UPDATE ON labs.interface_estacao,labs.interface_mapa,labs.interface_evento,
    labs.interface_ficha TO hx_cadastro;
GRANT SELECT,INSERT ON labs.interface_medicao,labs.interface_decisao TO hx_cadastro;
GRANT SELECT, INSERT, UPDATE ON labs.interfaceamento_maquina, labs.interfaceamento_lote, labs.interfaceamento_resultado TO hx_cadastro;
GRANT SELECT, INSERT ON labs.interfaceamento_txt TO hx_cadastro;
GRANT SELECT, INSERT ON labs.cq_material,labs.cq_codigo,labs.cq_acao_dia TO hx_cadastro;
GRANT UPDATE (fim) ON labs.cq_referencia,labs.cq_material,labs.cq_codigo TO hx_cadastro;

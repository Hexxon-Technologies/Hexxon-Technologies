"""Importação de corte integral do estoque por empresa e unidade, sem arquivos intermediários."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from uuid import UUID

BASE = Path(__file__).resolve().parent
CONSULTA = (BASE/'conciliar_labbio_estoque.sql').read_text()
GRAVAR = (BASE/'gravar_labbio_estoque.sql').read_text()


def captura():
    prefixo, resumo = CONSULTA.split('-- RESULTADO')
    return prefixo + ', inventario AS (' + resumo.strip().removesuffix(';') + """)
    SELECT jsonb_build_object('corte',statement_timestamp(),'resumo',resumo,
      'lotes',coalesce((SELECT jsonb_agg(to_jsonb(l)||jsonb_build_object('pendencias',a.pendencias) ORDER BY l.id)
                        FROM lotes l JOIN avaliados a USING(id)),'[]'::jsonb),
      'movimentos',coalesce((SELECT jsonb_agg(to_jsonb(m) ORDER BY m.id) FROM movimentos m),'[]'::jsonb))
    FROM inventario;"""


def executar(servico, sql):
    if not re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', servico):
        raise ValueError('Use um nome de serviço PostgreSQL, sem senha ou URL.')
    # A entrada e a saída podem conter dados confidenciais. Nunca ecoar a consulta ou a resposta bruta.
    p = subprocess.run(['psql','-X','-w','-qAt','-v','ON_ERROR_STOP=1','-d','service='+servico],
                       input=sql, capture_output=True, encoding='utf-8', timeout=100)
    if p.returncode:
        motivo = re.search(r'HX_(ESCOPO|VAZIO|CORTE_ALTERADO|CONFERENCIA)\b', p.stderr)
        raise RuntimeError(motivo.group(0) if motivo else 'Falha no PostgreSQL. Confira o serviço, o esquema e possíveis colisões.')
    return json.loads(p.stdout)


def assinatura(dados, org, unidade, autor):
    resumo = dados['resumo']
    if (not dados['lotes'] or resumo['orfaos'] or resumo['lotes']!=len(dados['lotes'])
        or resumo['movimentos']!=len(dados['movimentos'])
        or resumo['aptos']+resumo['pendentes']!=resumo['lotes']
        or resumo['aptos_movimentos']+resumo['pendentes_movimentos']!=resumo['movimentos']):
        raise ValueError('Recorte incompleto ou movimento sem lote. Transferência bloqueada.')
    conteudo = [str(org), str(unidade), str(autor), dados['lotes'], dados['movimentos']]
    return hashlib.sha256(json.dumps(conteudo, sort_keys=True, separators=(',',':')).encode()).hexdigest()


def transacao(dados, org, unidade, autor, aplicar, endereco):
    # A carga inteira é uma única linha hexadecimal de COPY, inclusive textos com quebras e barras.
    pacote = json.dumps(dict(dados,org=str(org),unidade=str(unidade),autor=str(autor),endereco=endereco))
    return """BEGIN;
CREATE TEMP TABLE transporte (linha text NOT NULL) ON COMMIT DROP;
COPY transporte FROM stdin;
""" + pacote.encode().hex() + "\n\\.\n" + """
CREATE TEMP TABLE pacote ON COMMIT DROP AS
SELECT convert_from(decode(linha,'hex'),'UTF8')::jsonb AS dados FROM transporte;
CREATE TEMP TABLE destino ON COMMIT DROP AS
SELECT (dados->>'org')::uuid org,(dados->>'unidade')::uuid unidade,(dados->>'autor')::uuid autor,
       (dados->>'corte')::timestamptz corte,dados->>'endereco' endereco FROM pacote;
""" + GRAVAR + ('\nCOMMIT;\n' if aplicar else '\nROLLBACK;\n')


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--origem',required=True,help='Serviço libpq com leitura dos lotes e movimentos')
    cli.add_argument('--empresa',help='Endereço interno da organização contratante')
    cli.add_argument('--destino',help='Serviço libpq da instalação autorizada da Hexxon')
    for nome in ('org','unidade','autor'):
        cli.add_argument('--'+nome,type=UUID)
    cli.add_argument('--aplicar', metavar='SHA256',help='Exige o código da simulação para esse recorte e destino')
    op=cli.parse_args()
    if not op.destino:
        if op.aplicar is not None:
            cli.error('Aplicação exige destino e simulação anterior.')
        print(json.dumps(executar(op.origem, 'BEGIN READ ONLY;\n'+CONSULTA+'\nCOMMIT;'),ensure_ascii=False))
        return
    if not op.empresa or not re.fullmatch(r'[a-z0-9]([a-z0-9-]{0,37}[a-z0-9])?',op.empresa):
        cli.error('Identifique o endereço interno da empresa com --empresa.')
    if op.origem==op.destino or not all((op.org,op.unidade,op.autor)):
        cli.error('Defina serviços distintos, organização, unidade e vínculo administrador.')
    dados=executar(op.origem,"BEGIN READ ONLY; SET LOCAL TIME ZONE 'UTC';\n"+captura()+'\nCOMMIT;')
    resumo_corte=assinatura(dados,op.org,op.unidade,op.autor)
    codigo=hashlib.sha256(json.dumps([op.origem,op.destino,op.empresa,resumo_corte]).encode()).hexdigest()
    if op.aplicar is not None and op.aplicar!=codigo:
        raise ValueError('Conteúdo ou destino diferente da simulação. Refaça a conferência.')
    resultado=executar(op.destino,transacao(dados,op.org,op.unidade,op.autor,aplicar=bool(op.aplicar),endereco=op.empresa))
    print(json.dumps(dict(modo='aplicado' if op.aplicar else 'simulação revertida',corte=dados['corte'],
                          resumo=dados['resumo'],codigo=codigo,resultado=resultado),ensure_ascii=False))


if __name__=='__main__':
    try:
        main()
    except (ValueError,RuntimeError,OSError,subprocess.TimeoutExpired) as e:
        sys.exit(str(e))

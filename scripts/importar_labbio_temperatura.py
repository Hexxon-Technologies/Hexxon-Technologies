"""Importação idempotente de Temperatura (pontos, medições e fotos) por empresa e unidade."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from uuid import UUID

BASE = Path(__file__).resolve().parent
CONSULTA = (BASE / 'conciliar_labbio_temperatura.sql').read_text()
GRAVAR = (BASE / 'gravar_labbio_temperatura.sql').read_text()
MAX_FOTO = 3 * 1024 * 1024


def captura():
    prefixo, resumo = CONSULTA.split('-- RESULTADO')
    return prefixo + ', inventario AS (' + resumo.strip().removesuffix(';') + """)
    SELECT jsonb_build_object('corte',statement_timestamp(),'resumo',resumo,
      'pontos',coalesce((SELECT jsonb_agg(to_jsonb(p) ORDER BY p.id) FROM pontos p),'[]'::jsonb),
      'medicoes',coalesce((SELECT jsonb_agg(to_jsonb(m) ORDER BY m.id) FROM medicoes m),'[]'::jsonb))
    FROM inventario;"""


def decodificar_foto(valor, nome):
    if not valor or not isinstance(valor, str) or not valor.strip():
        return None
    s = valor.strip()
    if s.startswith('http://') or s.startswith('https://'):
        return None
    b64 = s.split(',', 1)[1] if ',' in s and s.lower().startswith('data:') else s
    try:
        raw = base64.b64decode(b64, validate=False)
    except Exception:
        return None
    if not (12 <= len(raw) <= MAX_FOTO):
        return None
    if raw[:3] == b'\xff\xd8\xff':
        tipo, ext = 'image/jpeg', 'jpg'
    elif raw[:8] == b'\x89PNG\r\n\x1a\n':
        tipo, ext = 'image/png', 'png'
    elif raw[:4] == b'RIFF' and raw[8:12] == b'WEBP':
        tipo, ext = 'image/webp', 'webp'
    else:
        return None
    return dict(tipo=tipo, nome=(nome or f'foto.{ext}')[:160], hex=raw.hex(),
                sha256=hashlib.sha256(raw).hexdigest())


def preparar(dados):
    medicoes = []
    fotos_validas = 0
    for m in dados['medicoes']:
        item = dict(m)
        fmax = decodificar_foto(item.pop('photo_url', None), item.get('photo_filename'))
        fmin = decodificar_foto(item.pop('photo_min_url', None), item.get('photo_min_filename'))
        if fmax:
            fotos_validas += 1
            item['photo_max_tipo'] = fmax['tipo']
            item['photo_max_nome'] = fmax['nome']
            item['photo_max_hex'] = fmax['hex']
            item['photo_max_sha256'] = fmax['sha256']
        if fmin:
            fotos_validas += 1
            item['photo_min_tipo'] = fmin['tipo']
            item['photo_min_nome'] = fmin['nome']
            item['photo_min_hex'] = fmin['hex']
            item['photo_min_sha256'] = fmin['sha256']
        medicoes.append(item)
    resumo = dict(dados['resumo'], fotos_validas=fotos_validas)
    return dict(corte=dados['corte'], resumo=resumo, pontos=dados['pontos'], medicoes=medicoes)


def executar(servico, sql):
    if not re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', servico):
        raise ValueError('Use um nome de serviço PostgreSQL, sem senha ou URL.')
    p = subprocess.run(['psql', '-X', '-w', '-qAt', '-v', 'ON_ERROR_STOP=1', '-d', 'service=' + servico],
                       input=sql, capture_output=True, encoding='utf-8', timeout=120)
    if p.returncode:
        motivo = re.search(r'HX_(ESCOPO|VAZIO|CORTE_ALTERADO)\b', p.stderr)
        raise RuntimeError(motivo.group(0) if motivo else 'Falha no PostgreSQL. Confira serviço, esquema e colisões.')
    return json.loads(p.stdout)


def assinatura(dados, org, unidade, autor):
    resumo = dados['resumo']
    if (not dados['pontos'] or resumo['orfaos'] or resumo['pontos'] != len(dados['pontos'])
            or resumo['medicoes'] != len(dados['medicoes'])):
        raise ValueError('Recorte incompleto ou medição sem ponto. Transferência bloqueada.')
    conteudo = [str(org), str(unidade), str(autor), dados['pontos'],
                [{k: v for k, v in m.items() if k not in ('photo_max_hex', 'photo_min_hex')}
                 for m in dados['medicoes']]]
    return hashlib.sha256(json.dumps(conteudo, sort_keys=True, separators=(',', ':')).encode()).hexdigest()


def transacao(dados, org, unidade, autor, aplicar, endereco):
    pacote = json.dumps(dict(dados, org=str(org), unidade=str(unidade), autor=str(autor), endereco=endereco))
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
    cli.add_argument('--origem', required=True, help='Serviço libpq de origem (somente leitura)')
    cli.add_argument('--empresa', help='Endereço interno da organização contratante')
    cli.add_argument('--destino', help='Serviço libpq da instalação autorizada da Hexxon')
    for nome in ('org', 'unidade', 'autor'):
        cli.add_argument('--' + nome, type=UUID)
    cli.add_argument('--aplicar', metavar='SHA256', help='Código da simulação para gravar')
    op = cli.parse_args()
    if not op.destino:
        if op.aplicar is not None:
            cli.error('Aplicação exige destino e simulação anterior.')
        print(json.dumps(executar(op.origem, 'BEGIN READ ONLY;\n' + CONSULTA + '\nCOMMIT;'), ensure_ascii=False))
        return
    if not op.empresa or not re.fullmatch(r'[a-z0-9]([a-z0-9-]{0,37}[a-z0-9])?', op.empresa):
        cli.error('Identifique o endereço interno da empresa com --empresa.')
    if op.origem == op.destino or not all((op.org, op.unidade, op.autor)):
        cli.error('Defina serviços distintos, organização, unidade e vínculo administrador.')
    bruto = executar(op.origem, "BEGIN READ ONLY; SET LOCAL TIME ZONE 'UTC';\n" + captura() + '\nCOMMIT;')
    dados = preparar(bruto)
    resumo_corte = assinatura(dados, op.org, op.unidade, op.autor)
    codigo = hashlib.sha256(json.dumps([op.origem, op.destino, op.empresa, resumo_corte]).encode()).hexdigest()
    if op.aplicar is not None and op.aplicar != codigo:
        raise ValueError('Conteúdo ou destino diferente da simulação. Refaça a conferência.')
    resultado = executar(op.destino, transacao(dados, op.org, op.unidade, op.autor, bool(op.aplicar), op.empresa))
    print(json.dumps(dict(modo='aplicado' if op.aplicar else 'simulação revertida', corte=dados['corte'],
                          resumo=dados['resumo'], codigo=codigo, resultado=resultado), ensure_ascii=False))


if __name__ == '__main__':
    try:
        main()
    except (ValueError, RuntimeError, OSError, subprocess.TimeoutExpired) as e:
        sys.exit(str(e))

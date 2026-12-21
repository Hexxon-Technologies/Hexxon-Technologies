'use strict'

const byId = id => document.getElementById(id)
const roles = {administrador:'Administrador', tecnico:'Técnico', recepcao:'Recepção', financeiro:'Financeiro'}
const labels = {
  gerir_equipe_unidades:'Gerir equipe e unidades',
  configurar_marca_dominios:'Configurar marca e domínios',
  conciliar_estoque: 'Conferir e incorporar lotes importados',
  operar_qualidade_estoque:'Operar estoque, equipamentos e temperatura',
  consultar_cq: 'Consultar controle de qualidade',
  registrar_cq: 'Registrar medições, referências e documentos',
  corrigir_cq: 'Corrigir medições',
  importar_cq: 'Importar medições',
  anular_cq: 'Anular medições e rodadas de CQ',
  conferir_liberar_resultados:'Conferir resultados',
  lancar_atendimento_recepcao:'Operar recepção',
  consultar_financeiro_faturamento:'Consultar financeiro',
  controle_qualidade:'Controle de qualidade',
  estoque_reagentes:'Estoque de reagentes',
  manutencao_temperaturas:'Equipamentos, manutenção e temperaturas',
  integracao_cobas:'Integração COBAS',
  recepcao_resultados:'Recepção e WhatsApp IA',
  financeiro_ia:'Financeiro'
}
let session
let mode = 'login'
let areaRevision = 0

async function api(path, body, download=false) {
  const form = body instanceof URLSearchParams
  const response = await fetch('/portal/api/' + path, body === undefined ? {cache:'no-store'} : {
    method:'POST',
    headers: {'X-CSRF-TOKEN':session.csrf, 'Content-Type':form ? 'application/x-www-form-urlencoded' : 'application/json'},
    body: form ? body : JSON.stringify(body)
  })
  if (response.status===204) return null
  if (response.status===401 && session?.email) {
    resetArea()
    location.reload()
    throw new Error('Entre novamente no portal.')
  }
  if (response.ok && download) return response.blob()
  const result = await response.json().catch(()=>({}))
  if (!response.ok) throw Object.assign(new Error(result.erro || 'Não foi possível concluir. Atualize a página e confira os dados.'), {status:response.status})
  return result
}

async function apiStream(path, body, handlers={}, signal) {
  const response = await fetch('/portal/api/' + path, {
    method:'POST',
    headers: {'X-CSRF-TOKEN':session.csrf, 'Content-Type':'application/json', 'Accept':'text/event-stream'},
    body: JSON.stringify(body),
    signal
  })
  if (response.status===401 && session?.email) {
    resetArea()
    location.reload()
    throw new Error('Entre novamente no portal.')
  }
  if (!response.ok) {
    const result = await response.json().catch(()=>({}))
    throw Object.assign(new Error(result.erro || 'Não foi possível concluir. Atualize a página e confira os dados.'), {status:response.status})
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = '', donePayload = null
  const dispatch = block => {
    const lines = block.replace(/\r/g,'').split('\n')
    let event = 'message', data = []
    for (const line of lines) {
      if (line.startsWith('event:')) event = line.slice(6).trim()
      else if (line.startsWith('data:')) data.push(line.slice(5).trimStart())
    }
    if (!data.length) return
    const payload = JSON.parse(data.join('\n'))
    if (event==='meta') handlers.onMeta?.(payload)
    else if (event==='delta') handlers.onDelta?.(payload.texto || '')
    else if (event==='done') { donePayload = payload; handlers.onDone?.(payload) }
    else if (event==='error') throw Object.assign(new Error(payload.erro || 'Não foi possível concluir.'), {parcial:Boolean(payload.parcial)})
  }
  while (true) {
    const {value, done} = await reader.read()
    buffer += decoder.decode(value || new Uint8Array(), {stream:!done})
    let sep
    while ((sep = buffer.indexOf('\n\n')) !== -1) {
      const block = buffer.slice(0, sep)
      buffer = buffer.slice(sep + 2)
      if (block.trim()) dispatch(block)
    }
    if (done) {
      if (buffer.trim()) dispatch(buffer)
      break
    }
  }
  return donePayload
}

function changeMode(next) {
  mode = next
  const invite = next==='aceitar'
  const recover = next==='recuperar'
  byId('formTitle').textContent = invite ? 'Aceitar convite' : recover ? 'Recuperar senha' : 'Entrar no portal'
  byId('formHint').textContent = invite
    ? 'Informe o código recebido. Crie uma senha de 15 a 128 caracteres ou use a senha da sua conta do portal.'
    : recover
      ? 'Informe o código de recuperação emitido pela administração e crie uma nova senha de 15 a 128 caracteres.'
      : 'Use o e-mail do seu vínculo profissional.'
  byId('codeLabel').hidden = byId('code').disabled = !(invite || recover)
  if (byId('codeText')) byId('codeText').textContent = recover ? 'Código de recuperação' : 'Código do convite'
  byId('submit').textContent = invite ? 'Aceitar e entrar' : recover ? 'Redefinir senha e entrar' : 'Entrar'
  byId('toggle').textContent = invite ? 'Voltar ao login' : 'Aceitar convite'
  if (byId('recoverToggle')) byId('recoverToggle').textContent = recover ? 'Voltar ao login' : 'Recuperar senha'
  byId('error').textContent = ''
}

function showList(id, codes) {
  byId(id).replaceChildren(...codes.map(c => {
    const li = document.createElement('li')
    li.textContent = labels[c] || c
    return li
  }))
}

const navigation = document.querySelectorAll('#rail [data-page]')
function menu(open) {
  byId('menu').setAttribute('aria-expanded', String(open))
  byId('rail').classList.toggle('expanded',open)
}
byId('menu').onclick = () => menu(!byId('rail').classList.contains('expanded'))
document.addEventListener('keydown', e => {
  if (e.key==='Escape' && byId('rail').classList.contains('expanded')) {
    menu(false)
    byId('menu').focus()
  }
})
function display(page) {
  labsShell(page==='product')
  byId('product').hidden=page!=='product'
  menu(false)
  for (const button of navigation) {
    const active = button.dataset.page===page
    byId(button.dataset.page).hidden = !active
    if (active) {
      button.setAttribute('aria-current','page')
      byId('crumb').textContent = button.textContent.trim()
    } else button.removeAttribute('aria-current')
  }
}

function brand(c) {
  const logo=byId('logo')
  logo.hidden=!c?.piloto
  logo.alt=c?.piloto?c.empresa:''
  if (c?.piloto) logo.src='/portal/biodiagnostico.svg'
  else logo.removeAttribute('src')
  byId('monogram').hidden = Boolean(c?.piloto)
  byId('monogram').textContent = c?.sigla || c?.empresa || 'hexxon'
  byId('profileRole').textContent = roles[c?.papel] || ''
  const style = document.documentElement.style
  style.removeProperty('--hx-accent')
  style.removeProperty('--hx-soft')
  if (!/^#[0-9a-f]{6}$/i.test(c?.cor)) return
  const [r,g,b] = c.cor.slice(1).match(/../g).map(pair => {
    const v = parseInt(pair,16)/255
    return v<=.04045 ? v/12.92 : ((v+.055)/1.055)**2.4
  })
  const luminance = .2126*r + .7152*g + .0722*b
  style.setProperty('--hx-accent',luminance<.14 ? c.cor : 'color-mix(in srgb,'+c.cor+' 38%,black)')
  style.setProperty('--hx-soft','color-mix(in srgb,'+c.cor+' 9%,white)')
}

function resetArea() {
  conversa.reset()
  temperatura.reset()
  relatorios.reset()
  recepcao.reset()
  institucional.reset()
  areaRevision++
  display('home')
  brand(null)
  byId('area').hidden = true
  byId('labLinks').open = false
  byId('labLinks').hidden = true
  for (const key of ['labBio','temperatureLab']) byId(key).removeAttribute('href')
  for (const key of ['contractResult','cobas','permissions','modules','company','role','scope','labs','error'])
    byId(key).replaceChildren()
  byId('cobas').hidden = true
  return areaRevision
}

async function current(path, revision) {
  try { return await api(path) }
  catch (err) { if (revision===areaRevision) throw err }
}

async function renderArea(target) {
  const revision = resetArea()
  const id = byId('context').value
  if (!id) return
  const area = await current('contextos/' + id, revision)
  if (revision!==areaRevision) return
  const c = area.contexto
  brand(c)
  byId('company').textContent = c.empresa
  byId('role').textContent = roles[c.papel]
  byId('scope').textContent = c.unidade || 'Todas as unidades'
  showList('permissions', area.permissoes)
  const available = area.labsDisponivel && area.modulosLabs.length>0
  byId('labs').textContent=available?'Carregando rotinas…':'Nenhuma rotina laboratorial disponível para este vínculo.'
  byId('contractBox').hidden = !area.podeConsultarContrato
  byId('area').hidden = false
  if (available) {
    const view=target || 'inicio'
    routeTo(productRoutes[view],true)
    await navigate('product',view)
  } else {
    routeTo('',true)
    if (target==='modulos') display('rights')
  }
}

async function listContexts(target) {
  const revision = resetArea()
  const select = byId('context')
  const old = select.value
  select.replaceChildren()
  select.disabled = true
  byId('contextHint').textContent = ''
  const contexts = await current('contextos',revision)
  if (revision!==areaRevision) return
  select.replaceChildren(...contexts.map(c =>
    new Option([c.empresa, c.unidade || 'Todas as unidades', roles[c.papel]].join(' · '), c.vinculoId)))
  if (contexts.some(c=>c.vinculoId===old)) select.value=old
  else if (contexts.length>1) {
    select.prepend(new Option('Escolha um vínculo',''))
    select.value=''
  }
  select.disabled = !contexts.length
  byId('contextHint').textContent = contexts.length ? '' : 'Nenhum vínculo com acesso ativo.'
  await renderArea(target)
}

function routeTo(route,replace=false) {
  const url=route.startsWith('/') ? route : '/portal/'+route
  if (location.pathname+location.hash!==url) history[replace?'replaceState':'pushState'](null,'',url)
}
window.addEventListener('popstate',()=>{
  if (!session?.email || byId('area').hidden) return
  navigate(labRoute()?'product':location.hash==='#acessos'?'rights':'home',labRoute()).catch(fail)
})

async function navigate(page,view='inicio',options) {
  if (byId('area').hidden) { menu(false); return }
  clearDashboard()
  const revision = ++areaRevision
  byId('error').textContent=''
  byId('cobas').replaceChildren()
  byId('cobas').hidden = true
  byId('contractResult').textContent=''
  if (page==='product') {
    const base = 'contextos/'+byId('context').value
    menu(false)
    byId('dashboardStatus').textContent='Carregando…'
    const data = await current(base+'/produtos/labs'+(view==='inicio'?'/painel':''), revision)
    if (revision!==areaRevision) return
    byId('dashboardStatus').textContent=''
    const entry = data.entrada || data
    const links = entry.integracoes
    showList('modules', entry.modulos)
    if ((['auditoria','pendencias'].includes(view) && entry.contexto.papel!=='administrador')
        || (view==='pendencias' && !entry.modulos.includes('controle_qualidade'))
        || (view==='interfaceamento' && !entry.modulos.includes('manutencao_temperaturas'))
        || (nativeViews[view] && !entry.modulos.includes(nativeViews[view].module)) || (view==='temperatura' && !entry.temperaturas) || (view==='relatorios' && !entry.temperaturas && !Object.values(nativeViews).some(s=>entry.modulos.includes(s.module))) || (view==='cobas' && !links.cobas)) {
      routeTo(productRoutes.inicio,true)
      return navigate('product')
    }
    byId('labLinks').hidden = !links.labBio && !links.temperatura
    for (const [key,url] of [['labBio',links.labBio],['temperatureLab',links.temperatura]]) {
      byId(key).hidden = !url
      if (url) byId(key).href=url
      else byId(key).removeAttribute('href')
    }
    showLabView(entry,view,data.entrada?data:null,options)
    routeTo(productRoutes[view])
    return
  }
  routeTo(page==='rights'?'#acessos':'')
  display(page)
}
for (const button of navigation) button.onclick = () => navigate(button.dataset.page).catch(fail)

function fail(err) {
  if ([403,404].includes(err.status) && session?.email) resetArea()
  byId('dashboardStatus').textContent=''
  byId('error').textContent = err.message
  byId('error').scrollIntoView({block:'nearest'})
}

function labsPath() { return 'contextos/'+byId('context').value+'/produtos/labs/' }

byId('toggle').onclick = () => changeMode(mode==='aceitar'?'login':'aceitar')
if (byId('recoverToggle')) byId('recoverToggle').onclick = () => changeMode(mode==='recuperar'?'login':'recuperar')
byId('loginForm').onsubmit = async e => {
  e.preventDefault()
  byId('submit').disabled = true
  const email = byId('email').value.trim()
  const senha = byId('password').value
  try {
    if (mode==='aceitar') {
      await api('aceitar',{email, senha, codigo:byId('code').value.trim()})
      byId('code').value=''
      changeMode('login')
    } else if (mode==='recuperar') {
      await api('recuperar',{email, senha, codigo:byId('code').value.trim()})
      byId('code').value=''
      changeMode('login')
    }
    await api('login', new URLSearchParams({username:email,password:senha}))
    accountChange()
  } catch (err) {
    fail(err)
    byId('password').value=''
    byId('submit').disabled = false
  }
}
byId('leave').onclick = async () => {
  try { await api('sair',{}); accountChange() }
  catch (err) { fail(err) }
}
byId('context').onchange = async () => {
  const target=byId('product').hidden && byId('area').hidden ? labRoute() : null
  if (!target) routeTo('',true)
  try {
    await renderArea(target)
  } catch (err) { fail(err) }
}
byId('refresh').onclick = () => { routeTo('',true); byId('error').textContent=''; listContexts().catch(fail) }
byId('viewContract').onclick = async () => {
  const revision = areaRevision
  try {
    const value = await api('contextos/' + byId('context').value + '/contrato')
    if (revision===areaRevision) {
      const state = {vigente:'Vigente', pendente:'Pendente', pausada:'Pausada', encerrada:'Encerrada', avulso:'Avulso'}
      const brl = new Intl.NumberFormat('pt-BR',{style:'currency',currency:'BRL'})
      byId('contractResult').textContent = [state[value.situacao],brl.format(value.mensalidadeCentavos/100)+'/mês'].join(' · ')
    }
  } catch (err) { if (revision===areaRevision) { fail(err); byId('contractResult').textContent='' } }
}

function appendText(parent, tag, value) {
  const node = document.createElement(tag)
  node.textContent = value
  parent.append(node)
  return node
}

byId('showCobas').onclick = async () => {
  const revision = areaRevision
  const section = byId('cobas')
  const vinculoId=byId('context').value
  const path='contextos/' + vinculoId + '/cobas'
  const pending=document.createElement('div')
  pending.textContent='Consultando a estação…'
  section.replaceChildren(pending)
  section.hidden=false
  const active=()=>revision===areaRevision && pending.isConnected
  if (byId('showCobas').dataset.mode==='real' && typeof interfaceamentoReal==='function') {
    interfaceamentoReal(pending,vinculoId)
    return
  }
  try {
    const lote=await api(path)
    if (!active()) return
    const dados=await api(path+'/bancada')
    if (!active()) return
    miraBancada(pending,dados,async pedido=>{
      if (!active()) throw new Error('Sessão alterada.')
      return api(path+'/bancada',pedido)
    },lote,undefined,realHost=>interfaceamentoReal(realHost,vinculoId))
  } catch (err) {
    if (!active()) return
    if (err.status===401) return fail(err)
    if (typeof interfaceamentoReal==='function') {
      interfaceamentoReal(pending,vinculoId)
      return
    }
    if (err.status===403) return fail(err)
    pending.textContent=err.message
  }
}

async function start() {
  session = await api('sessao')
  byId('guest').hidden = Boolean(session.email)
  byId('leave').hidden = !session.email
  byId('gate').hidden = Boolean(session.email)
  byId('workspace').hidden = !session.email
  if (labRoute() && !session.email) {
    document.title='Entrar · Hexxon Labs'
    document.querySelector('#guest .identity span').textContent='Hexxon Labs'
    document.querySelector('#gate h1').textContent='Hexxon Labs'
  }
  if (session.email) {
    byId('signedIn').textContent = session.email
    await listContexts(labRoute() || (location.hash==='#acessos'?'modulos':null))
  }
}
start().catch(fail)
window.addEventListener('pageshow',e=>{ if (e.persisted) location.reload() })

const account = 'BroadcastChannel' in window ? new BroadcastChannel('hexxon-portal') : null
if (account) account.onmessage = () => location.reload()
function accountChange() {
  account?.postMessage('atualizar')
  location.reload()
}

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
  recepcao_resultados:'Recepção de resultados',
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

function changeMode(next) {
  mode = next
  const invite = next==='aceitar'
  byId('formTitle').textContent = invite ? 'Aceitar convite' : 'Entrar no portal'
  byId('formHint').textContent = invite
    ? 'Informe o código recebido. Crie uma senha de 15 a 128 caracteres ou use a senha da sua conta do portal.'
    : 'Use o e-mail do seu vínculo profissional.'
  byId('codeLabel').hidden = byId('code').disabled = !invite
  byId('submit').textContent = invite ? 'Aceitar e entrar' : 'Entrar'
  byId('toggle').textContent = invite ? 'Voltar ao login' : 'Aceitar convite'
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
  clearForm()
  byId("exports").hidden=true
  areaRevision++
  display('home')
  brand(null)
  byId('area').hidden = true
  byId('labLinks').open = false
  byId('labLinks').hidden = true
  for (const key of ['labBio','temperatureLab']) byId(key).removeAttribute('href')
  for (const key of ['contractResult','temperature','cobas','permissions','modules','company','role','scope','labs','error'])
    byId(key).replaceChildren()
  byId('temperature').hidden = byId('cobas').hidden = true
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

async function navigate(page,view='inicio',pointId) {
  if (byId('area').hidden) { menu(false); return }
  clearForm()
  byId("exports").hidden=true
  clearDashboard()
  byId('showTemperature').disabled=false
  const revision = ++areaRevision
  byId('error').textContent=''
  byId('temperature').replaceChildren()
  byId('cobas').replaceChildren()
  byId('temperature').hidden = byId('cobas').hidden = true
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
    if ((nativeViews[view] && !entry.modulos.includes(nativeViews[view].module)) || (view==='temperatura' && !entry.temperaturas) || (view==='cobas' && !links.cobas)) {
      routeTo(productRoutes.inicio,true)
      return navigate('product')
    }
    byId('labLinks').hidden = !links.labBio && !links.temperatura
    for (const [key,url] of [['labBio',links.labBio],['temperatureLab',links.temperatura]]) {
      byId(key).hidden = !url
      if (url) byId(key).href=url
      else byId(key).removeAttribute('href')
    }
    showLabView(entry,view,data.entrada?data:null,pointId)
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

const labForm = byId('writeLab')
const point = byId('point')
let submission
let labRevision = 0
function labsPath() { return 'contextos/'+byId('context').value+'/produtos/labs/' }

function clearForm() {
  labRevision++
  labForm.hidden = true
  labForm.reset()
  for (const input of labForm.querySelectorAll('input')) input.disabled=false
  point.replaceChildren()
  byId('labNotice').textContent=''
  byId('labHint').textContent=''
  byId('newReading').disabled=false
  byId('saveLab').disabled=false
  byId('changeLabForm').disabled=false
  byId('cancelLab').disabled=false
  submission=null
}

function formMode(createPoint) {
  submission=crypto.randomUUID()
  byId('pointLabel').hidden=point.disabled=createPoint
  byId('newPoint').hidden=byId('newPoint').disabled=!createPoint
  byId('changeLabForm').hidden=!point.options.length
  byId('changeLabForm').textContent=createPoint?'Voltar à medição':'Novo ponto'
  byId('labTitle').textContent=createPoint?'Cadastrar ponto':'Registrar medição'
  byId('saveLab').textContent=createPoint?'Salvar ponto':'Salvar medição'
  byId('labHint').textContent=createPoint?'Informe os limites do ponto em graus Celsius.'
    :'Data e hora do registro automáticas · '+session.email
  byId('low').value=byId('high').value=''
  labForm.hidden=false
  byId('newReading').disabled=true
  if (createPoint) byId('pointName').focus()
  else point.focus()
}
byId('changeLabForm').onclick=()=>formMode(!point.disabled)
byId('cancelLab').onclick=()=>{ clearForm(); byId('newReading').focus() }

byId('newReading').onclick=()=>beginReading()
async function beginReading(pointId){
  clearForm()
  const revision=labRevision
  byId('newReading').disabled=true
  byId('error').textContent=''
  try {
    const points=await api(labsPath()+'pontos')
    if (revision!==labRevision) return
    for (const p of points) point.add(new Option(p.nome+' · '+p.codigo,p.id))
    if (pointId && pointId!=='new') {
      if (!points.some(p=>p.id===pointId)) {
        byId('labNotice').textContent='Ponto indisponível. Atualize a visão geral.'
        byId('newReading').disabled=false
        return
      }
      point.value=pointId
    }
    if (!points.length) byId('labNotice').textContent='Cadastre o primeiro ponto para registrar uma medição.'
    formMode(!points.length)
  } catch (err) {
    if (revision===labRevision) { byId('newReading').disabled=false; fail(err) }
  }
}

labForm.onsubmit=async e=>{
  e.preventDefault()
  if (labForm.hidden || byId('saveLab').disabled) return
  const revision=labRevision
  const creating=point.disabled
  const data={envio:submission,minima:byId('low').valueAsNumber,maxima:byId('high').valueAsNumber}
  const notice=byId('labNotice')
  if (data.minima>data.maxima) {
    notice.textContent='A mínima deve ser menor ou igual à máxima.'
    byId('low').focus()
    return
  }
  if (creating) Object.assign(data,{nome:byId('pointName').value.trim(),
    codigo:byId('pointCode').value.trim().toUpperCase(),categoria:byId('category').value})
  else data.ponto=point.value
  const actions=[...labForm.querySelectorAll('button,input')]
  if (!creating) actions.push(point)
  actions.forEach(b=>b.disabled=true)
  notice.textContent='Salvando…'
  try {
    const receipt=await api(labsPath()+(creating?'pontos':'temperaturas'),data)
    if (revision!==labRevision) return
    if (creating) {
      point.add(new Option(data.nome+' · '+data.codigo,receipt.id))
      point.value=receipt.id
      actions.forEach(b=>b.disabled=false)
      formMode(false)
      notice.textContent='Ponto cadastrado. Informe a medição.'
      byId('low').focus()
    } else {
      clearForm()
      notice.textContent='Medição registrada.'
      await byId('showTemperature').onclick()
    }
  } catch (err) {
    if (revision!==labRevision) return
    if ([403,404].includes(err.status)) fail(err)
    else notice.textContent=err.message
  } finally {
    if (revision===labRevision) actions.forEach(b=>b.disabled=false)
  }
}

for (const button of document.querySelectorAll('[data-format]')) button.onclick=async()=>{
  const revision=areaRevision
  const format=button.dataset.format
  button.disabled=true
  try {
    const file=await api(labsPath()+'temperaturas/'+format,undefined,true)
    if (revision!==areaRevision) return
    const link=document.createElement('a')
    link.href=URL.createObjectURL(file)
    link.download='temperaturas.'+format
    link.click()
    setTimeout(()=>URL.revokeObjectURL(link.href),30000)
  } catch(err) {
    if (revision===areaRevision) fail(err)
  } finally { button.disabled=false }
}

let historyRevision=0
byId('showTemperature').onclick = async () => {
  const request=++historyRevision
  byId('exports').hidden=true
  const revision = areaRevision
  const section = byId('temperature')
  section.hidden = false
  section.textContent = 'Consultando histórico…'
  byId('error').textContent=''
  byId('showTemperature').disabled = true
  try {
    const rows = await api(labsPath()+'temperaturas')
    if (revision!==areaRevision || request!==historyRevision) return
    byId('exports').hidden=!rows.length
    section.textContent = rows.length ? '' : 'Nenhuma medição registrada neste mês.'
    const degrees = n => n==null ? '—' : n.toLocaleString('pt-BR')+' °C'
    for (const row of rows) {
      const line = appendText(section,'div','')
      const place = appendText(line,'div','')
      appendText(place,'strong',row.ponto)
      appendText(place,'small',row.data.split('-').reverse().join('/')+' · '+(row.hora?.slice(0,5) || '—'))
      if (row.responsavel) appendText(place,'small',row.responsavel)
      appendText(line,'span','Mín. '+degrees(row.minima)+' · Máx. '+degrees(row.maxima))
    }
  } catch (err) {
    if (revision===areaRevision && request===historyRevision) { section.hidden=true; fail(err) }
  } finally { if (request===historyRevision) byId('showTemperature').disabled=false }
}


byId('toggle').onclick = () => changeMode(mode==='login'?'aceitar':'login')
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
  section.hidden = true
  section.replaceChildren()
  try {
    const lote = await api('contextos/' + byId('context').value + '/cobas')
    if (revision!==areaRevision) return
    appendText(section, 'h4', lote.origem)
    appendText(section, 'p', `${lote.fichas.length} fichas · ${lote.fichasRetidas} fichas retidas · ${lote.blocosRetidos} ${lote.blocosRetidos===1?'bloco':'blocos'} fora da fila`)
    const list = appendText(section, 'ul', '')
    for (const ficha of lote.fichas) {
      const resumo = ficha.medicoes.map(m => [m.exame, m.valor, m.unidade].join(' ')).join(' · ')
      appendText(list, 'li', `${ficha.amostra} · ${resumo}`)
    }
    appendText(section, 'small', `Coletor ${lote.revisaoColetor} · fila ${lote.revisaoFila} · dados de ensaio`)
    section.hidden = false
  } catch (err) { if (revision===areaRevision) fail(err) }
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

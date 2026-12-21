
'use strict'

const byId = id => document.getElementById(id)
const form = byId('register')
const fields = form.elements
const dialog = byId('sheet')
const tabs = document.querySelectorAll('[data-view]')
const brl = new Intl.NumberFormat('pt-BR', {style:'currency', currency:'BRL'})
const money = cents => brl.format(cents / 100)
const normal = value => value.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g,'')
const names = {
  pendente:'Pendente', vigente:'Vigente', pausada:'Pausada', encerrada:'Encerrada',
  avulso:'Sem assinatura', ativa:'Ativa', em_preparacao:'Em preparação', falha:'Falha',
  site:'Site personalizado', software:'Software sob medida', mensalidade:'Mensalidade',
  parceria:'Parceria gratuita', teste:'Teste gratuito', empresa:'Empresa', autonomo:'Profissional autônomo'
}
let clients = []
let view = 'all'
const clientList = new HxPage([],10,c=>[c.nome,c.responsavel,c.endereco,c.unidade].join(' '))
let returnClient
let loadSequence=0
let step, customAddress, lastRequest
let saving = false

function text(parent, tag, label, css = '') {
  const node = document.createElement(tag)
  node.className = css
  node.textContent = label
  parent.append(node)
  return node
}

function brand(parent, client) {
  const group = text(parent, 'span', '', 'client')
  const initials = client.nome.trim().slice(0,2).toUpperCase()
  const badge = text(group, 'span', initials, 'badge')
  badge.setAttribute('aria-hidden', 'true')
  badge.style.color = client.cor
  badge.style.backgroundColor = client.cor + '16'
  // O contorno mantém a marca visível mesmo quando o cliente escolhe uma cor clara.
  if (parseInt(client.cor.slice(1,3),16) + 2 * parseInt(client.cor.slice(3,5),16) > 420) {
    badge.style.color = '#202820'
    badge.style.backgroundColor = client.cor
    badge.style.border = '1px solid var(--line)'
  }
  const line = text(group, 'span', '')
  text(line, 'strong', client.nome)
  text(line, 'small', client.endereco + '.example')
  return group
}

function selection(client) {
  return [client.labs ? 'Hexxon Labs' : '', names[client.projeto]].filter(Boolean).join(' + ')
}

function render() {
  const pending = client => client.implantacao === 'pendente'
  const show = {all:()=>true, pending, project:client=>Boolean(client.projeto) && !client.labs}
  byId('total').textContent = clients.length
  byId('pending').textContent = clients.filter(pending).length
  byId('income').textContent = money(clients.reduce((sum,c)=>sum+c.mensalidadeCentavos,0))
  for (const button of tabs) button.setAttribute('aria-pressed', String(button.dataset.view===view))
  const [key,direction]=byId('sortClients').value.split(':')
  clientList.key=key
  clientList.direction=Number(direction)
  clientList.rows=clients.filter(show[view])
  const {rows:visible,pages,total}=clientList.view()
  byId('clientPages').hidden=pages===1
  byId('pageNumber').textContent='Página '+clientList.page+' de '+pages
  byId('previousClients').disabled=clientList.page===1
  byId('nextClients').disabled=clientList.page===pages
  const rows = byId('rows')
  rows.replaceChildren()
  for (const client of visible) {
    const button = text(rows,'button','','entry')
    button.setAttribute('aria-label','Consultar '+client.nome)
    button.setAttribute('aria-description',[selection(client),pending(client)?'Implantação pendente':'',names[client.situacao],money(client.mensalidadeCentavos)].filter(Boolean).join(' · '))
    button.dataset.client=client.id
    button.onclick = () => details(client)
    brand(button,client)
    const contract=text(button,'span',selection(client),'contract')
    if(pending(client))text(contract,'small','Implantação pendente','deployment')
    text(button,'span',names[client.situacao],'pill '+client.situacao)
    text(button,'span',money(client.mensalidadeCentavos),'amount')
    text(button,'span','→','arrow')
  }
  if (!visible.length) {
    const empty=text(rows,'div','','empty')
    text(empty,'p',clients.length?'Nenhum cliente corresponde aos filtros.':'Nenhum cliente cadastrado.')
    if(clients.length) text(empty,'button','Limpar filtros','hx-btn plain').onclick=()=>{
      view='all'
      byId('search').value=''
      resetClients()
      byId('search').focus()
    }
  }
  byId('counter').textContent = `${total} de ${clients.length} clientes`
}

function resetClients(){
  clientList.search(byId('search').value)
  render()
}
byId('sortClients').onchange=resetClients
for(const [id,offset] of [['previousClients',-1],['nextClients',1]]){
  byId(id).onclick=()=>{
    clientList.page+=offset
    render()
    byId('rows').querySelector('button')?.focus()
  }
}
async function load() {
  const sequence=++loadSequence
  byId('rows').setAttribute('aria-busy','true')
  byId('reload').disabled = true
  try {
    const response = await authorized('/api/resumo',{cache:'no-store'})
    if (!response.ok) throw new Error()
    const result = await response.json()
    if (!result.ficticio || !['dev','homologacao'].includes(result.ambiente)) throw new Error()
    if(sequence!==loadSequence)return
    clients = result.empresas
    byId('environment').textContent = result.ambiente==='dev' ? 'Desenvolvimento' : 'Homologação'
    byId('notice').textContent = ''
    byId('new').disabled = false
    render()
  } catch {
    if(sequence!==loadSequence)return
    byId('notice').textContent = 'Não foi possível atualizar a lista. Confira o servidor e tente Atualizar.'
    byId('new').disabled = true
  } finally {
    if(sequence===loadSequence){
      byId('rows').setAttribute('aria-busy','false')
      byId('reload').disabled = false
    }
  }
}

function summary(box,client,review) {
  box.replaceChildren()
  brand(box,client).classList.add('dialog-brand')
  const items = text(box,'dl','')
  function item(label,value) {
    const row = text(items,'div','')
    text(row,'dt',label)
    text(row,'dd',value)
  }
  item('Tipo',names[client.tipo])
  item('Unidade',client.unidade)
  item('Responsável',client.responsavel)
  item('Cor da marca',client.cor.toUpperCase())
  item('Contratação',selection(client))
  if (client.labs) {
    item('Plano',names[client.plano])
    item('Mensalidade do Labs',money(review ? client.mensalidadeCentavos : client.valorPlanoCentavos))
    if (!review) {
      item('Assinatura',names[client.situacao])
      item('Implantação',names[client.implantacao] || 'A definir')
    }
  }
  if (client.projeto) {
    item('Criação única',money(client.criacaoCentavos))
    item('Manutenção mensal',money(client.manutencaoCentavos))
  }
  if (review) {
    item('Proposta mensal',money(client.mensalidadeCentavos + client.manutencaoCentavos))
    text(box,'p','O cadastro não ativa a assinatura nem a manutenção. Nenhuma cobrança ou mensagem será enviada.')
  } else item('Mensal vigente',money(client.mensalidadeCentavos))
}

function details(client,created=false) {
  dialog.classList.toggle('hx-drawer',!created)
  returnClient=String(client.id)
  byId('title').textContent = created ? 'Cliente cadastrado' : 'Ficha do cliente'
  form.hidden = true
  const box = byId('details')
  box.hidden = false
  summary(box,client,false)
  if (created) text(box,'p','Cadastro gravado no ambiente de teste. Nenhuma comunicação foi enviada.')
  const bar = text(box,'div','','actions split')
  const manage = text(bar,'button','Gerenciar organização','primary')
  manage.type = 'button'
  manage.onclick = () => {
    dialog.close()
    openOrganization(client.id)
  }
  if (!dialog.open) dialog.showModal()
  dialog.scrollTop = 0
  byId('close').focus({preventScroll:true})
}

function section(id,show) {
  byId(id).hidden = byId(id).disabled = !show
}
function syncFields() {
  if (!customAddress) fields.endereco.value = normal(fields.nome.value).replace(/[^a-z0-9]+/g,'-').slice(0,39).replace(/^-|-$/g,'')
  byId('domain').textContent = fields.endereco.value ? `${fields.endereco.value}.example` : 'Apenas letras minúsculas sem acentos, números e hífens.'
  byId('swatch').textContent = fields.cor.value.toUpperCase()
  section('system',fields.labs.checked)
  section('intelSetup',fields.labs.checked && byId('intelEnable').checked && !byId('intelNew').hidden)
  if(byId('intelSetup').hidden) byId('intelKey').value=byId('intelPass').value=''
  section('project',Boolean(fields.projeto.value))
  byId('subscription').hidden = fields.mensalidade.disabled = fields.plano.value!=='mensalidade'
  byId('site-note').hidden = fields.projeto.value!=='site'
}

function payload() {
  const amount = field => Math.round(field.valueAsNumber * 100)
  const labs = fields.labs.checked
  const plano = labs ? fields.plano.value : null
  const projeto = fields.projeto.value || null
  return {
    nome: fields.nome.value.trim(), endereco: fields.endereco.value.trim().toLowerCase(),
    unidade: fields.unidade.value.trim(), responsavel: fields.responsavel.value.trim(),
    tipo: fields.tipo.value, cor: fields.cor.value, labs, plano, projeto,
    mensalidadeCentavos: plano==='mensalidade' ? amount(fields.mensalidade) : 0,
    criacaoCentavos: projeto ? amount(fields.criacao) : 0,
    manutencaoCentavos: projeto ? amount(fields.manutencao) : 0
  }
}

function go(next) {
  step = next
  byId('progress').textContent = `Etapa ${step} de 3`
  byId('error').textContent = ''
  section('identity',step===1)
  section('contract',step===2)
  byId('review').hidden = step!==3
  byId('back').textContent = step===1 ? 'Cancelar' : 'Voltar'
  byId('submit').textContent = ['Continuar','Revisar cadastro','Cadastrar cliente'][step-1]
  if (step===3) {
    summary(byId('review'),payload(),true)
    if (!byId('intelSetup').hidden) text(byId('review'),'p','Hexxon Intelligence · Equipe · Limite mensal de US$ '+byId('intelLimit').value)
  }
  dialog.scrollTop = 0
  const target = [fields.nome,fields.labs,byId('submit')][step-1]
  target.focus({preventScroll:true})
}

byId('new').onclick = () => {
  dialog.classList.remove('hx-drawer')
  byId('title').textContent = 'Novo cliente'
  byId('details').hidden = true
  form.hidden = false
  form.reset()
  customAddress = false
  lastRequest = null
  syncFields()
  dialog.showModal()
  go(1)
}
form.oninput = event => {
  if (event.target===fields.endereco) customAddress = true
  syncFields()
  byId('error').textContent = ''
}
function fail(message) {
  byId('error').textContent = message
  byId('error').scrollIntoView({block:'nearest'})
}
function busy(state) {
  saving = state
  for (const id of ['submit','back','close']) byId(id).disabled = state
  byId('submit').textContent = state ? 'Salvando…' : 'Cadastrar cliente'
}
form.onsubmit = async event => {
  event.preventDefault()
  if (saving) return
  const client = payload()
  if (step===1) {
    if (!client.nome || !client.unidade || !client.responsavel) return fail('Informe nome, unidade e responsável.')
    if (!/^[a-z0-9]([a-z0-9-]{0,37}[a-z0-9])?$/.test(client.endereco) || ['www','app','admin','api','labs'].includes(client.endereco)) {
      return fail('Escolha um endereço livre, com letras sem acento, números e hífens entre palavras.')
    }
    return go(2)
  }
  if (step===2) {
    if (!client.labs && !client.projeto) return fail('Selecione Hexxon Labs, um projeto avulso ou os dois.')
    return go(3)
  }
  // Uma nova tentativa com os mesmos dados conserva o identificador da requisição.
  const body = JSON.stringify(client)
  if (lastRequest?.body!==body) lastRequest = {body,pedidoId:crypto.randomUUID()}
  busy(true)
  try {
    const response = await authorized('/api/empresas',{
      method:'POST', headers:{'Content-Type':'application/json'},
      body:JSON.stringify({...client,pedidoId:lastRequest.pedidoId}),signal:AbortSignal.timeout(15000)
    })
    const result = await response.json()
    if (!response.ok) return fail(result.erro || 'Revise os dados e tente novamente.')
    view='all'
    byId('search').value=''
    clientList.search('')
    await load()
    const aviso=await intelligence.configureNew(result.id)
    details(result,true)
    if(aviso)text(byId('details'),'p',aviso,'hx-notice')
  } catch {
    fail('Não foi possível confirmar o cadastro. Tente novamente com os mesmos dados.')
  } finally {
    busy(false)
  }
}
byId('close').onclick = () => dialog.close()
dialog.oncancel = event => { if (saving) event.preventDefault() }
byId('back').onclick = () => step===1 ? dialog.close() : go(step-1)
for (const button of tabs) button.onclick = () => { view=button.dataset.view;resetClients() }
byId('search').oninput = resetClients
byId('reload').onclick = load

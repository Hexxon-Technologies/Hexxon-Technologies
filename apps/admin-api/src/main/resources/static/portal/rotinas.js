'use strict'

const nativeViews={
  qualidade:{module:'controle_qualidade',title:'Revisões documentais',create:'Nova revisão',name:'Documento',code:'Referência',date:'Prazo de revisão',active:'Pendentes',closed:'Revisadas',finish:'Concluir revisão'},
  reagentes:{module:'estoque_reagentes',title:'Lotes de reagentes',create:'Novo lote',name:'Reagente',code:'Lote',date:'Validade',active:'Lotes ativos',closed:'Arquivados',finish:'Arquivar'},
  equipamentos:{module:'manutencao_temperaturas',title:'Agenda de manutenção',create:'Agendar manutenção',name:'Equipamento',code:'Patrimônio',date:'Data prevista',active:'Agendadas',closed:'Concluídas',finish:'Concluir manutenção'}
}
const elNative=id=>document.getElementById(id)
const nativeDialog=elNative('nativeDialog')
let nativeSession=null

function resetNative() {
  resetCQ()
  nativeSession=null
  estoque.reset()
  manutencao.reset()
  nativeDialog.close()
  elNative('nativeWork').hidden=true
  for (const key of ['nativeStats','nativeList','nativeFields','nativeUnit','nativeNotice','actionContext','nativeError'])
    elNative(key).replaceChildren()
  elNative('nativeSearch').value=''
}

function openNative(view,filter,destino) {
  const spec=nativeViews[view]
  resetCQ()
  elNative('nativeWork').hidden=false
  elNative('newNative').textContent='+ '+spec.create
  elNative('nativeTitle').textContent=spec.title
  elNative('nativeFilter').replaceChildren(new Option('Todas','all'),new Option(spec.active,'active'),
    new Option(view==='reagentes'?'Vencidos':'Em atraso','late'),new Option(spec.closed,'closed'))
  elNative('nativeSearch').placeholder=spec.name+' ou '+spec.code.toLowerCase()
  if (view==='reagentes') estoque.start()
  if (view==='equipamentos') manutencao.start()
  if (filter && filter!=='review') elNative('nativeFilter').value=filter
  if (destino?.codigo) elNative('nativeSearch').value=destino.codigo
  loadNative(view,destino?.unidade,'',filter==='review',destino)
}

function nativeFailure(error,host) {
  if ([401,403,404].includes(error.status)) fail(error)
  else host.textContent=error.message
}

async function loadNative(view,unit,notice='',review=false,destino) {
  const state={view,spec:nativeViews[view],path:labsPath()+'rotinas/'+view}
  nativeSession=state
  suspendCQ()
  const selector=elNative('nativeUnit')
  elNative('nativeNotice').textContent='Carregando…'
  elNative('nativeList').replaceChildren()
  elNative('nativeStats').replaceChildren()
  elNative('newNative').disabled=true
  if (view==='reagentes') estoque.loading()
  if (view==='equipamentos') manutencao.loading()
  try {
    const data=await api(state.path+(unit?'?unidade='+unit:''))
    if (state!==nativeSession) return
    Object.assign(state,data)
    selector.replaceChildren(...data.unidades.map(u=>new Option(u.nome,u.id)))
    selector.value=data.unidade
    selector.parentElement.hidden=data.unidades.length===1
    elNative('newNative').disabled=view==='qualidade' && !state.acoesCQ.includes('registrar_cq')
    renderNative()
    if (review && !elNative('stockReview').hidden) {
      elNative('stockReview').open=true
      elNative('stockReview').querySelector('summary').focus()
    }
    if (view==="qualidade") openCQ(state,destino)
    elNative('nativeNotice').textContent=notice
  } catch (error) {
    if (state===nativeSession) nativeFailure(error,elNative('nativeNotice'))
  }
}

function localDate(value) { return value.split('-').reverse().join('/') }
function normalized(text) { return text.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase() }

function renderNative() {
  if (!nativeSession?.itens) return
  const {spec,itens,hoje,view}=nativeSession
  if (view==='reagentes') return estoque.render(nativeSession)
  if (view==='equipamentos') return manutencao.render(nativeSession)
  const active=itens.filter(i=>!i.encerrado)
  const late=active.filter(i=>i.prazo<hoje)
  const stats=elNative('nativeStats')
  stats.replaceChildren()
  const counts=[[spec.active,active.length],['Em atraso',late.length],[spec.closed,itens.length-active.length]]
  for (const [label,count] of counts) {
    const cell=appendText(stats,'div','')
    appendText(cell,'span',label)
    appendText(cell,'strong',count)
  }
  const search=normalized(elNative('nativeSearch').value.trim())
  const filter=elNative('nativeFilter').value
  const list=elNative('nativeList')
  list.replaceChildren()
  for (const item of itens) {
    const overdue=!item.encerrado && item.prazo<hoje
    if ((filter==='active' && item.encerrado) || (filter==='closed' && !item.encerrado) ||
        (filter==='late' && !overdue) || !normalized(item.nome+' '+item.codigo).includes(search)) continue
    const row=appendText(list,'article','')
    row.className='lab-line'
    const info=appendText(row,'div','')
    appendText(info,'strong',item.nome)
    appendText(info,'small',spec.code+' '+item.codigo+' · '+spec.date+' '+localDate(item.prazo))
    const tag=appendText(row,'span',item.encerrado?(view==='qualidade'?'Revisada':'Concluída'):
      overdue?('Em atraso'):item.prazo===hoje?'Hoje':'Pendente')
    tag.className='hx-tag'
    tag.dataset.state=overdue?'warning':item.encerrado?'success':'default'
    const actions=appendText(row,'div','')
    actions.className='lab-actions'
    const action=(label,key)=>{
      if (view==='qualidade' && key!=='historico' && !nativeSession.acoesCQ.includes('registrar_cq')) return
      const button=appendText(actions,'button',label)
      button.onclick=()=>nativeAction(key,item)
    }
    if (item.encerrado) action('Reabrir','reabrir')
    else {
      action('Reagendar','agendar')
      action(spec.finish,'encerrar')
    }
    action('Histórico','historico')
  }
  if (!list.childElementCount) appendText(list,'p',itens.length?'Nenhum registro corresponde aos filtros.':'Nenhum registro nesta unidade.')
}

function nativeField(key,label,type='text',limit=100) {
  const wrap=appendText(elNative('nativeFields'),'label',label)
  const field=appendText(wrap,'input','')
  field.name=key
  field.type=type
  field.required=key!=='nota'
  if (type==='text') field.maxLength=limit
  if (type==='number') { field.min='1'; field.max='100000000'; field.step='1' }
  return field
}

async function nativeAction(action,item) {
  const state=nativeSession
  if (state.view==='reagentes') return estoque.open(state,action,item)
  if (state.view==='equipamentos') return manutencao.open(state,action,item)
  const {spec,unidade,path}=state
  const titles={criar:spec.create,entrada:'Entrada',saida:'Saída',encerrar:spec.finish,
    reabrir:'Reabrir',agendar:'Reagendar',historico:'Histórico'}
  const task={envio:crypto.randomUUID(),unidade,acao:action,id:item?.id,revisao:item?.revisao}
  state.task=task
  const fields=elNative('nativeFields')
  fields.replaceChildren()
  elNative('actionHeading').textContent=titles[action]
  elNative('actionContext').textContent=[elNative('nativeUnit').selectedOptions[0].text,item?.nome,item?.codigo].filter(Boolean).join(' · ')
  elNative('nativeError').textContent=''
  const submit=elNative('commitNative')
  submit.hidden=action==='historico'
  submit.disabled=false
  submit.textContent=action==='criar'?'Salvar':titles[action]
  if (action==='criar') {
    nativeField('nome',spec.name)
    nativeField('codigo',spec.code,'text',60)
  }
  if (action==='criar' || action==='agendar') nativeField('prazo',spec.date,'date').value=item?.prazo || ''
  if (action==='entrada'||action==='saida') nativeField('quantidade','Quantidade em unidades','number')
  if (action!=='historico') nativeField('nota','Observação administrativa (opcional)','text',240)
  nativeDialog.showModal()
  fields.querySelector('input')?.focus()
  if (action!=='historico') return
  fields.textContent='Consultando…'
  try {
    const history=await api(path+'/'+item.id+'/historico?unidade='+unidade)
    if (state!==nativeSession || task!==state.task) return
    fields.replaceChildren()
    for (const event of history) {
      const entry=appendText(fields,'article','')
      appendText(entry,'strong',titles[event.acao]+(event.quantidade?' · '+event.quantidade+' un.':''))
      appendText(entry,'small',new Date(event.instante).toLocaleString('pt-BR')+' · '+event.autor)
      appendText(entry,'small',spec.date+' '+localDate(event.prazo))
      if (event.nota) appendText(entry,'p',event.nota)
    }
  } catch (error) {
    if (state===nativeSession && task===state.task) nativeFailure(error,fields)
  }
}

elNative('nativeForm').onsubmit=async e=>{
  e.preventDefault()
  const state=nativeSession
  const submit=elNative('commitNative')
  if (!state?.task || submit.disabled || submit.hidden) return
  const values=Object.fromEntries(new FormData(e.currentTarget))
  if (state.view==='reagentes') estoque.prepare(values)
  if (state.view==='equipamentos') manutencao.prepare(values)
  submit.disabled=true
  submit.setAttribute('aria-busy','true')
  elNative('cancelNative').disabled=elNative('closeNative').disabled=true
  elNative('nativeError').textContent=''
  const task=state.task
  try {
    const review=task.acao==='conciliar'
    if (review) {
      const confirmar=values.confirmar==='on'
      delete values.confirmar
      await api(state.path+'/conciliar',{origem:task.origem,confirmar,
        lote:{...values,acao:'criar',unidade:state.unidade,envio:task.envio}})
    } else await api(state.path,{...task,...values})
    if (state!==nativeSession) return
    nativeDialog.close()
    if (state.view==='qualidade' || (state.view==='equipamentos' && task.acao==='criar')) {
      elNative('nativeSearch').value=''
      elNative('nativeFilter').value='all'
    } else if (task.acao==='criar') estoque.clearFilters()
    await loadNative(state.view,state.unidade,review?'Lote conciliado. A origem foi preservada.':'Alteração registrada.')
    if (review && nativeSession?.unidade===state.unidade) {
      const queue=elNative('stockReview')
      if (!queue.hidden) queue.open=true
      const next=queue.querySelector('button') || elNative('nativeSearch')
      next.focus()
    }
  } catch(error) {
    if (state!==nativeSession || state.task!==task) return
    submit.disabled=false
    nativeFailure(error,elNative('nativeError'))
  } finally {
    submit.removeAttribute('aria-busy')
    elNative('cancelNative').disabled=elNative('closeNative').disabled=false
  }
}
nativeDialog.oncancel=e=>{ if (elNative('closeNative').disabled) e.preventDefault() }
elNative('cancelNative').onclick=elNative('closeNative').onclick=()=>nativeDialog.close()
elNative('newNative').onclick=()=>nativeAction('criar')
elNative('nativeSearch').oninput=renderNative
elNative('nativeFilter').onchange=renderNative
elNative('nativeUnit').onchange=elNative('reloadNative').onclick=event=>{
  if (event.target.id==='nativeUnit' && nativeSession?.view==='reagentes') estoque.clearFilters()
  if (event.target.id==='nativeUnit' && nativeSession?.view==='equipamentos') {
    elNative('nativeSearch').value=''
    elNative('nativeFilter').value='all'
  }
  if (nativeSession) loadNative(nativeSession.view,elNative('nativeUnit').value)
}

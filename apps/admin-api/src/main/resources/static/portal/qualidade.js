'use strict'

const cq=id=>document.getElementById('cq'+id)
const cqAreas={bioquimica:'Bioquímica',coagulacao:'Coagulação',hematologia:'Hematologia',imunologia:'Imunologia',
  parasitologia:'Parasitologia',microbiologia:'Microbiologia',uroanalise:'Uroanálise'}
const cqModes={desvio:'Média e desvio padrão',intervalo:'Intervalo',percentual:'Tolerância percentual',texto:'Resultado qualitativo'}
const cqTabs=document.querySelectorAll('#cqTabs button')
let cqActiveArea='bioquimica'
let cqState=null
let cqTab='medicoes'
let cqRequest=0
const cqNumber=n=>n==null?'—':n.toLocaleString('pt-BR',{maximumFractionDigits:8})
const cqTime=value=>new Date(value).toLocaleString('pt-BR')
const cqAdd=(parent,tag,text,cls)=>{
  const element=document.createElement(tag)
  element.textContent=text
  if (cls) element.className=cls
  parent.append(element)
  return element
}
function cqButton(parent,label,click) {
  const b=cqAdd(parent,'button',label)
  b.type='button'
  b.onclick=click
  return b
}
function cqSelect(select,items) {
  select.replaceChildren(...Object.entries(items).map(([id,title])=>new Option(title,id)))
}
function suspendCQ() {
  cqRequest++
  cqState=null
  document.querySelectorAll('dialog.cqb').forEach(d=>d.close())
  cq('Dialog').close()
  for (const id of ['Fields','Content','Summary','Ref','Error','Scope']) cq(id).replaceChildren()
  cq('Tabs').hidden=cq('Work').hidden=true
}
function resetCQ() {
  suspendCQ()
  cqTab='medicoes'
  cq('From').value=cq('To').value=''
  cqActiveArea='bioquimica'
  cqExpand(false)
  for (const button of cq('Nav').children) button.removeAttribute('aria-current')
  cq('Sed').hidden=cq('Bio').hidden=true
  cq('Exams').hidden=false
  byId('documentsWork').hidden=byId('newNative').hidden=false
}
function openCQ(state,destino) {
  cqState={state,refs:[],series:null,ref:null}
  cqSetArea(Object.hasOwn(cqAreas,destino?.area)?destino.area:cqActiveArea)
  if (destino?.referencia) {
    cqState.selected=destino.referencia
    cq('From').value=cq('To').value=destino.data
  }
  cq('Tabs').hidden=false
  cqSwitch(cqTab)
}
function cqCan(action) { return cqState.state.acoesCQ.includes(action+'_cq') }
function cqPath(path) { return labsPath()+'cq/'+path+'?unidade='+cqState.state.unidade }
function cqNotice(text) { byId('nativeNotice').textContent=text }
function cqSwitch(tab) {
  cqTab=tab
  cqRequest++
  for (const b of cqTabs) b.setAttribute('aria-pressed',String(b.dataset.cq===tab))
  const doc=tab==='documentos'
  byId('documentsWork').hidden=!doc
  byId('newNative').hidden=!doc || !cqCan('registrar')
  cq('Work').hidden=doc
  cqNotice('')
  if (!doc) cqLoad(cqState.selected)
}
for (const b of cqTabs) b.onclick=()=>cqSwitch(b.dataset.cq)
function cqExpand(open) {
  cq('Nav').hidden=!open
  cq('Toggle').setAttribute('aria-expanded',String(open))
}
function cqSetArea(area) {
  cqActiveArea=area
  for(const b of cqTabs) {
    b.hidden=area==='bioquimica' && !['medicoes','referencias'].includes(b.dataset.cq)
    if(b.dataset.cq==='referencias') b.textContent=area==='bioquimica'?'Materiais e referências':'Referências'
  }
  cq('Sed').hidden=area!=='uroanalise'
  cq('Bio').hidden=area!=='hematologia'
  cq('Exams').hidden=true
  byId('crumb').textContent=labsViews.qualidade+' / '+cqAreas[area]
  for (const button of cq('Nav').children) {
    if (button.dataset.area===area) button.setAttribute('aria-current','location')
    else button.removeAttribute('aria-current')
  }
}
for (const [area,name] of Object.entries(cqAreas)) {
  const button=cqButton(cq('Nav'),name,()=>{
    if (!cqState) return goLab('qualidade',{destino:{area}})
    menu(false)
    if (area!==cqActiveArea || cqTab==='documentos') {
      cqSetArea(area)
      cqState.selected=null
      cqSwitch(area==='bioquimica'||['serie','bio','sed','exames','documentos'].includes(cqTab)?'medicoes':cqTab)
    }
    byId('viewTitle').focus({preventScroll:true})
    window.scrollTo(0,0)
  })
  button.dataset.area=area
}
cq('Ref').onchange=()=>cqLoad(cq('Ref').value)

function cqIdentity(r) {
  return [r.nome,r.nivel,r.lote,r.equipamento,localDate(r.inicio)].filter(Boolean).join(' · ')
}
function cqParam(r) {
  const value=cqNumber
  switch (r.modo) {
    case 'desvio':return 'Alvo '+value(r.alvo)+' · DP '+value(r.dp)+ (r.limite==null?'':' · Limite CV '+value(r.limite)+'%')
    case 'percentual':return 'Alvo '+value(r.alvo)+' ± '+value(r.percentual)+'%'
    case 'intervalo':return value(r.minimo)+' a '+value(r.maximo)
    case 'texto':return 'Esperado · '+r.esperado
  }
}

async function cqLoad(selected,message='') {
  const request=++cqRequest
  const current=cqState
  const area=cqActiveArea
  cq('Work').classList.remove('cqb-daily')
  cq('Content').classList.remove('cqb-content')
  cq('Content').textContent='Carregando…'
  cq('Summary').replaceChildren()
  cq('Ref').replaceChildren()
  cq('Ref').parentElement.hidden=['referencias','area','bio','sed','pdf','exames','importacoes','deriva'].includes(cqTab)
  cq('Period').hidden=['referencias','pdf','exames','importacoes','deriva'].includes(cqTab)
  cq('Pncq').hidden=cq('Set').hidden=cq('Group').hidden=cq('Print').hidden=cq('Create').hidden=cq('Export').hidden=cq('Import').hidden=true
  cqNotice(message)
  try {
    if(area==='bioquimica' && ['medicoes','referencias'].includes(cqTab)) {
      await cqBioWorkspace(current,request)
      return
    }
    if (cqTab==='deriva') {
      current.ref=current.series=null
      triagem.deriva(cq('Content'),current,area)
      return
    }
    const [refs,exams]=await Promise.all([
      ['bio','sed','pdf'].includes(cqTab)?[]:api(cqPath('referencias')),
      area==='bioquimica' && !['area','pdf','importacoes'].includes(cqTab)?api(cqPath('exames')):[]
    ])
    if (request!==cqRequest) return
    current.refs=refs.filter(r=>r.area===area)
    current.exams=exams
    if (cqTab==='importacoes') {
      current.ref=current.series=null
      const data=await api(cqPath('importacoes')+'&area='+area)
      if (request===cqRequest) cqImports(current,data)
      return
    }
    if (cqTab==='exames') {
      current.ref=current.series=null
      cqCatalog(current)
      return
    }
    const dates=new URLSearchParams()
    if (cq('From').value) dates.set('inicio',cq('From').value)
    if (cq('To').value) dates.set('fim',cq('To').value)
    if (cqTab==='pdf' || cqTab==='sed') {
      current.ref=current.series=null
      const pdf=cqTab==='pdf'
      const data=await api(pdf?cqPath('gestao')+'&area='+area:cqPath('sedimentos')+'&'+dates)
      if (request===cqRequest) {
        if (pdf) cqReports(current,data,area)
        else cqSediments(current,data)
      }
      return
    }
    if (cqTab==='bio') {
      current.ref=current.series=null
      const data=await api(cqPath('comparativos')+'&'+dates)
      if (request===cqRequest) cqBioReport(current,data)
      return
    }
    if (cqTab==='area') {
      current.ref=null
      current.series=null
      const rows=await api(cqPath('historico')+'&area='+area+'&'+dates)
      if (request===cqRequest) cqAreaReport(current,rows,area)
      return
    }
    current.ref=current.refs.find(r=>r.id===selected) || (current.refs.length===1 || cqTab==='referencias'?current.refs[0]:null)
    if (!current.ref && current.refs.length) cq('Ref').add(new Option('Selecione o controle e o lote',''))
    if (cqTab!=='referencias') current.selected=current.ref?.id
    current.series=null
    for (const r of current.refs) cq('Ref').add(new Option(cqIdentity(r)+(r.ativo?'':' · Inativo'),r.id))
    if (current.ref) {
      cq('Ref').value=current.ref.id
      if (cqTab!=='referencias') {
        const data=await api(cqPath('registros')+'&referencia='+current.ref.id+'&'+dates)
        if (request!==cqRequest) return
        current.series=data
      }
    }
    if (request===cqRequest) cqRender()
  } catch (err) {
    if (request===cqRequest) nativeFailure(err,cq('Content'))
  }
}

function cqImports(current,rows) {
  const root=cq('Content')
  root.replaceChildren()
  const refs=new Map(current.refs.map(r=>[r.id,r]))
  cqAdd(cq('Summary'),'strong','Importações de '+cqAreas[cqActiveArea])
  cqAdd(cq('Summary'),'small','Envios recebidos pelo servidor nesta unidade')
  const panel=cqAdd(root,'section','','hx-panel')
  if (!rows.length) {
    cqAdd(panel,'p','Nenhum envio nesta área. Em Medições, selecione a referência para importar um CSV.')
    return
  }
  const filter=cqField(panel,'situacao','Situação','select')
  cqSelect(filter,{all:'Todos os envios',failed:'Recusados',ok:'Concluídos'})
  const list=cqAdd(panel,'div','')
  function render() {
    list.replaceChildren()
    for (const item of rows) {
      const failed=!!item.erro
      if (filter.value!=='all' && (filter.value==='failed')!==failed) continue
      const ref=refs.get(item.referencia)
      const line=cqAdd(list,'article','','lab-line')
      const details=cqAdd(line,'div','')
      cqAdd(details,'strong',item.arquivo)
      if (ref) cqAdd(details,'small',cqIdentity(ref))
      cqAdd(details,'small',cqTime(item.instante)+' · '+item.autor)
      cqAdd(details,'small',item.incluidos+' de '+item.total+' registros salvos · Envio '+item.id.slice(0,8))
      if (failed) cqAdd(details,'p','Registro '+item.linhaErro+' · '+item.erro)
      const tag=cqAdd(line,'span',failed?'Recusado':'Concluído','hx-tag')
      tag.dataset.state=failed?'error':'success'
      if (ref) cqButton(line,'Ver série',()=>{
        current.selected=ref.id
        cq('From').value=cq('To').value=''
        cqSwitch('medicoes')
      })
    }
    if (!list.childElementCount) cqAdd(list,'p','Nenhum envio com esta situação.')
  }
  filter.onchange=render
  render()
}

function cqCancelled(root,rows) {
  if (!rows.length) return
  const panel=cqAdd(root,'details','','hx-panel cq-cancelled')
  cqAdd(panel,'summary','Medições anuladas ('+rows.length+')')
  cqAdd(panel,'small','Fora dos cálculos e das novas emissões. A data e a rodada originais continuam reservadas.')
  for (const item of rows.slice().reverse()) {
    const a=item.atual
    const line=cqAdd(panel,'article','','lab-line')
    const info=cqAdd(line,'div','')
    cqAdd(info,'strong',localDate(a.data)+' · '+a.rodada+' · '+(a.observado || cqNumber(a.valor)))
    cqAdd(info,'small','Anulada por '+a.autor+' · '+cqTime(a.instante))
    cqAdd(info,'p','Motivo · '+a.motivo)
    cqLotLink(info,a)
    cqButton(line,'Histórico',()=>cqEdit('history',item))
    if (a.grupo) cqButton(line,'Ver rodada',()=>cqOpenGroup(a.grupo))
  }
}

function cqCatalog(current) {
  const {exams,refs}=current
  const root=cq('Content')
  root.replaceChildren()
  cq('Create').hidden=!cqCan('registrar')
  cq('Create').textContent='+ Novo exame'
  cq('Create').onclick=()=>cqEdit('exam')
  cqAdd(cq('Summary'),'strong','Catálogo de Bioquímica')
  const active=exams.filter(e=>e.ativo).length
  cqAdd(cq('Summary'),'small',active===1?'1 exame ativo nesta unidade':active+' exames ativos nesta unidade')
  const panel=cqAdd(root,'section','','hx-panel')
  if (!exams.length) {
    cqAdd(panel,'h2','Cadastre o primeiro exame')
    cqAdd(panel,'p','Defina o nome e a unidade de medida para reutilizar em cada nível e lote.')
    return
  }
  const search=cqField(panel,'busca','Buscar por exame ou unidade de medida','search','',100,false)
  const list=cqAdd(panel,'div','')
  function render() {
    list.replaceChildren()
    for (const exam of exams) {
      if (!(exam.nome+' '+exam.medida).toLowerCase().includes(search.value.trim().toLowerCase())) continue
      const line=cqAdd(list,'article','','lab-line cq-exam')
      const info=cqAdd(line,'div','')
      cqAdd(info,'strong',exam.nome)
      const count=refs.filter(r=>r.exameId===exam.id).length
      cqAdd(info,'small',(exam.medida || 'Sem unidade de medida')+' · '+count+(count===1?' referência':' referências'))
      const tag=cqAdd(line,'span',exam.ativo?'Ativo':'Inativo','hx-tag')
      tag.dataset.state=exam.ativo?'success':'warning'
      const actions=cqAdd(line,'div','','lab-actions')
      if (!cqCan('registrar')) continue
      if (exam.ativo) cqButton(actions,'Nova referência',()=>cqEdit('ref',{exameId:exam.id}))
      cqButton(actions,exam.ativo?'Inativar':'Reativar',()=>cqEdit('toggle',exam))
    }
    if (!list.children.length) cqAdd(list,'p','Nenhum exame encontrado.')
  }
  search.oninput=render
  render()
}

function cqPost(a,status) {
  return 'Pós-calibração · '+cqNumber(a.posValor)+' em '+localDate(a.posData)+' · CV '+cqNumber(a.posCv)+'% · '+(status==='APROVADO'?'Dentro do limite':'Fora do limite')
}

function cqWarnings(host,r,today) {
  if (!r.exameId) return
  const warn=text=>{cqAdd(host,'span',text,'hx-tag').dataset.state='warning'}
  if (!r.ativo) warn('Exame inativo · histórico preservado')
  if (r.conflito) warn('Vigências sobrepostas · confira a versão e o lote')
  const days=(Date.parse(r.fim)-Date.parse(today))/86400000
  if (r.inicio<=today && days>=0 && days<=7)
    warn(days===0?'Vence hoje':days===1?'Vence amanhã':'Vence em '+days+' dias')
}

function cqRender() {
  const {refs,ref,series,state}=cqState
  const root=cq('Content')
  root.replaceChildren()
  const creating=!ref || cqTab==='referencias'
  const register=cqCan('registrar')
  cq('Pncq').hidden=!register || cqActiveArea!=='coagulacao'
  cq('Set').hidden=!register || !['imunologia','uroanalise'].includes(cqActiveArea)
  cq('Create').hidden=!register || !creating && (!!ref.conjunto || !ref.ativo)
  cq('Create').textContent=creating?'+ Nova referência':'+ Nova medição'
  cq('Create').onclick=()=>creating?cqEdit('ref'):cqPrepareEntry('new')
  cq('Import').hidden=!cqCan('importar') || creating || !!ref.conjunto || !ref.ativo
  if(cqActiveArea==='bioquimica') cq('Create').hidden=true
  cq('Group').hidden=cqActiveArea==='bioquimica' || !register || !refs.some(r=>r.ativo)
  cq('Print').hidden=cq('Export').hidden=!series?.resultados.length
  if (!ref && refs.length) {
    cqAdd(root,'p','Há mais de uma referência nesta área. Selecione a série para consultar ou registrar medições.')
    return
  }
  if (!ref) {
    const box=cqAdd(root,'div','','hx-panel')
    cqAdd(box,'h2','Primeira referência de '+cqAreas[cqActiveArea])
    cqAdd(box,'p','Cadastre o controle, o lote e a vigência para iniciar a série com dados fictícios.')
    return
  }
  if (cqTab==='referencias') {
    cqAdd(cq('Summary'),'strong',refs.length===1?'1 referência':refs.length+' referências')
    for (const r of refs) {
      const box=cqAdd(root,'article','','hx-panel')
      const head=cqAdd(box,'div','','split')
      cqAdd(head,'h2',r.nome+' · '+r.nivel)
      cqButton(head,'Ver medições',()=>{cqState.selected=r.id; cqSwitch('medicoes')})
      cqAdd(box,'p','Lote '+r.lote+' · '+cqParam(r)+' '+r.medida+(r.equipamento?' · '+r.equipamento:''))
      if (r.fabricante) cqAdd(box,'small',r.fabricante)
      cqAdd(box,'small',localDate(r.inicio)+' a '+(r.fim?localDate(r.fim):'em aberto')+' · '+r.autor+' · '+cqTime(r.criadaEm))
      const validity=cqAdd(box,'span',state.hoje>r.fim?'Vencida':state.hoje<r.inicio?'Futura':'Vigente','hx-tag')
      if (state.hoje>r.fim) validity.dataset.state='warning'
      cqWarnings(box,r,state.hoje)
      if (r.conjunto) {
        cqAdd(box,'small','Conjunto · item '+r.ordem)
        if (register && r.ordem===1) cqButton(box,'Nova versão do conjunto',()=>cqEdit('set',r))
      } else if (register && r.ativo) cqButton(box,'Criar nova versão',()=>cqEdit('ref',r))
    }
    return
  }
  const start=cq('From').value, end=cq('To').value
  const period=[start && 'de '+localDate(start),end && 'até '+localDate(end)].filter(Boolean).join(' ')
  cqAdd(cq('Summary'),'p',byId('company').textContent+' · '+(period || 'Todo o histórico'),'cq-print')
  cqAdd(cq('Summary'),'small',cqAreas[ref.area]+' · '+cqIdentity(ref))
  cqAdd(cq('Summary'),'strong',cqParam(ref)+' '+ref.medida)
  cqAdd(cq('Summary'),'small','Vigência de '+localDate(ref.inicio)+' a '+(ref.fim?localDate(ref.fim):'em aberto'))
  cqWarnings(cq('Summary'),ref,state.hoje)
  const rows=series.resultados
  const stats=cqAdd(root,'div','','cq-stats')
  const totals=[['Medições',rows.length],['Com sinal',rows.filter(x=>x.sinais.length).length]]
  if (ref.modo!=='texto') totals.push(['Média',cqNumber(series.media)],['DP amostral',series.desvio==null?'—':series.desvio.toLocaleString('pt-BR',{maximumFractionDigits:4})])
  for (const [title,value] of totals) {
    const block=cqAdd(stats,'div','')
    cqAdd(block,'span',title)
    cqAdd(block,'strong',value)
  }
  if (!rows.length) {
    cqAdd(root,'p','Nenhuma medição ativa nesta referência e período.')
    cqCancelled(root,series.anuladas)
    return
  }
  if (ref.modo==='desvio') {
    const pending=rows.filter(x=>x.pendente).length
    const block=cqAdd(stats,'div','')
    cqAdd(block,'span','Pós-calibração pendente')
    cqAdd(block,'strong',pending)
  }
  if (cqTab==='grafico') cqChart(root,rows,ref)
  assistencia.serie(root,ref,rows,start,end)
  const panel=cqAdd(root,'section','','hx-panel')
  const head=cqAdd(panel,'div','','split')
  cqAdd(head,'h2','Histórico da série')
  const filter=cqAdd(head,'select','')
  filter.setAttribute('aria-label','Filtrar medições')
  cqSelect(filter,{all:'Todas',signal:'Com sinal',edited:'Com revisões'})
  const printedFilter=cqAdd(head,'span','','cq-print')
  const list=cqAdd(panel,'div','')
  function renderRows() {
    printedFilter.textContent=filter.selectedOptions[0].textContent
    list.replaceChildren()
    for (const x of rows.slice().reverse()) {
      if (filter.value==='signal' && !x.sinais.length || filter.value==='edited' && x.atual.revisao===1) continue
      const a=x.atual
      const line=cqAdd(list,'article','','lab-line')
      const info=cqAdd(line,'div','')
      cqAdd(info,'strong',localDate(a.data)+' · '+a.rodada)
      cqAdd(info,'small',a.autor+' · Versão '+a.revisao)
      cqLotLink(info,a)
      if (a.segundaLeitura!=null) cqAdd(info,'small','Leituras '+cqNumber(a.primeiraLeitura)+' e '+cqNumber(a.segundaLeitura)+' · '+a.segundoAutor)
      const number=cqAdd(line,'div','')
      cqAdd(number,'strong',a.observado || cqNumber(a.valor)+' '+ref.medida)
      if (x.z!=null) cqAdd(number,'small','Z '+cqNumber(x.z)+' · Variação '+cqNumber(x.variacao)+(x.variacao==null?'':'%'))
      if (a.posData) cqAdd(number,'small',cqPost(a,x.posStatus))
      if (ref.exameId && x.z!=null && a.sinaisGravados==null) cqAdd(info,'small','Sinais reconstruídos do histórico anterior')
      const badge=cqAdd(line,'span',[x.situacao,...x.sinais].join(' · '),'hx-tag')
      if (x.sinais.length) badge.dataset.state=x.situacao==='Alerta'?'warning':'error'
      const actions=cqAdd(line,'div','','lab-actions')
      cqButton(actions,'Histórico',()=>cqEdit('history',x))
      if (cqCan('corrigir') && a.segundaLeitura==null) cqButton(actions,'Corrigir',()=>cqEdit('correct',x))
      if (register && x.pendente) cqButton(actions,'Pós-calibração',()=>cqEdit('post',x))
      if (a.grupo) cqButton(actions,'Ver rodada',()=>cqOpenGroup(a.grupo))
      if (cqCan('anular') && !a.grupo) cqButton(actions,'Anular',()=>cqEdit('cancel',x)).className='cq-danger'
    }
    if (!list.childElementCount) cqAdd(list,'p','Nenhuma medição com este filtro.')
  }
  filter.onchange=renderRows
  renderRows()
  cqCancelled(root,series.anuladas)
}

function cqChart(root,rows,ref) {
  const panel=cqAdd(root,'section','','hx-panel')
  const z=ref.modo==='desvio'
  cqAdd(panel,'h2',z?'Levey–Jennings':ref.modo==='texto'?'Resultados observados':'Valores registrados')
  if (ref.modo==='texto') {
    const totals=new Map()
    for (const x of rows) totals.set(x.atual.observado,(totals.get(x.atual.observado)||0)+1)
    for (const [label,n] of totals) cqAdd(panel,'p',label+' · '+n)
    return
  }
  const points=rows.slice(-60)
  const values=points.map(x=>z?x.z:x.atual.valor)
  const lo=z?-Math.max(4,...values.map(Math.abs)):Math.min(...values)-1
  const hi=z?-lo:Math.max(...values)+1
  const y=v=>216-(v-lo)*194/(hi-lo)
  const x=i=>points.length===1?367:64+i*614/(points.length-1)
  function svg(parent,type,props) {
    const el=document.createElementNS('http://www.w3.org/2000/svg',type)
    for(const [k,v] of Object.entries(props)) el.setAttribute(k,v)
    parent.append(el)
    return el
  }
  const scroll=cqAdd(panel,'div','','cq-chart')
  const chart=svg(scroll,'svg',{viewBox:'0 0 720 254',role:'img','aria-label':'Série cronológica com '+values.length+' registros. Valores no histórico.'})
  for (const tick of z?[-3,-2,-1,0,1,2,3]:[lo,(lo+hi)/2,hi]) {
    svg(chart,'line',{x1:60,x2:686,y1:y(tick),y2:y(tick),stroke:z && Math.abs(tick)>=2?'#bb8662':'#bdc9c1','stroke-dasharray':tick===0?'none':'5 4'})
    svg(chart,'text',{x:52,y:y(tick)+4,'text-anchor':'end'}).textContent=z?tick+' DP':Number(tick.toPrecision(4))
  }
  svg(chart,'polyline',{points:values.map((v,i)=>x(i)+','+y(v)).join(' '),stroke:'var(--hx-accent)','stroke-width':2,fill:'none'})
  points.forEach((item,i)=>{
    const dot=svg(chart,'circle',{cx:x(i),cy:y(values[i]),r:4,fill:item.sinais.length?'var(--hx-danger)':'var(--hx-accent)'})
    svg(dot,'title',{}).textContent=localDate(item.atual.data)+' · '+item.atual.rodada+' · '+cqNumber(values[i])
    if (i%Math.ceil(points.length/6)===0) svg(chart,'text',{x:x(i),y:240,'text-anchor':'middle'}).textContent=localDate(item.atual.data).slice(0,5)
  })
  cqAdd(panel,'small','Últimos '+points.length+' registros · Estatísticas do período · Sinais em vermelho')
}
function cqField(host,name,title,type='text',value='',max=100,required=true) {
  const label=cqAdd(host,'label',title)
  const input=cqAdd(label,type==='select'?'select':'input','')
  if (type!=='select') input.type=type
  if (type==='number') input.step='any'
  if (type==='text') input.maxLength=max
  input.name=name
  input.required=required
  input.value=value??''
  return input
}

function cqLotPicker(current,host,date) {
  if (!current.stock?.length) return
  const lots=cqField(host,'reagente','Lote de reagente (opcional)','select','',0,false)
  const hint=cqAdd(host,'small','')
  hint.id='cqLotHint'
  lots.setAttribute('aria-describedby',hint.id)
  lots.parentElement.classList.add('hx-field')
  function filter() {
    const previous=lots.value
    lots.replaceChildren(new Option('Sem vínculo de estoque',''))
    for (const item of current.stock) {
      if (!date.value || item.prazo<date.value || (item.recebimento && item.recebimento>date.value)) continue
      const label=[item.nome,item.codigo,item.fabricante,'Val. '+localDate(item.prazo)].filter(Boolean).join(' · ')
      lots.add(new Option(label,item.id,false,previous===item.id))
    }
    const invalid=previous && !lots.value
    if (invalid) lots.add(new Option('Lote incompatível com a data',previous,false,true))
    const warning='Escolha um lote válido ou confirme a opção sem vínculo.'
    lots.setCustomValidity(invalid?warning:'')
    lots.setAttribute('aria-invalid',invalid?'true':'false')
    hint.textContent=invalid?warning:lots.options.length===1?'Nenhum lote disponível para esta data.':
      'Vincular o lote mantém o saldo de estoque.'
  }
  lots.onchange=filter
  date.addEventListener('change',filter)
  filter()
}

function cqLotLink(host,record) {
  if (!record.loteReagente) return
  cqAdd(host,'small','Reagente · '+record.loteReagente)
  if (!cqStockEnabled() || !record.reagenteId) return
  cqButton(host,'Rastrear lote',()=>{
    const current=cqState
    const dialog=cq('Dialog')
    const fields=cq('Fields')
    cq('Heading').textContent='Rastreabilidade do lote'
    cq('Scope').textContent=[byId('nativeUnit').selectedOptions[0].text,record.loteReagente].join(' · ')
    cq('Save').hidden=true
    cq('Close').disabled=false
    cq('Form').onsubmit=event=>event.preventDefault()
    cq('Error').textContent=''
    fields.replaceChildren()
    const panel=cqAdd(fields,'div','')
    dialog.showModal()
    cqTrace(panel,current.state,record.reagenteId,dialog,true)
  }).className='hx-btn plain'
}

// O estoque mantém o painel original montado para não perder filtros, contexto ou foco de retorno.
function cqRastrearLote(state,item,host) {
  if (!state.consultaCQ) return
  const line=cqAdd(host,'div','','hx-row')
  const panel=cqAdd(host,'div','')
  panel.id='stockCqTrace'
  panel.hidden=true
  const button=cqButton(line,'Medições de CQ',()=>{
    panel.hidden=!panel.hidden
    button.setAttribute('aria-expanded',String(!panel.hidden))
    if (!panel.hidden) {
      const content=cqAdd(panel,'div','')
      cqTrace(content,state,item.id,nativeDialog,false)
    } else panel.replaceChildren()
  })
  button.className='hx-btn plain'
  button.setAttribute('aria-expanded','false')
  button.setAttribute('aria-controls',panel.id)
}

async function cqTrace(panel,state,id,dialog,inCQ) {
  const active=()=>state===nativeSession && panel.isConnected && dialog.open
  panel.setAttribute('aria-busy','true')
  const status=cqAdd(panel,'small','Consultando medições…')
  status.setAttribute('role','status')
  try {
    const data=await api(labsPath()+'cq/rastreabilidade?'+new URLSearchParams({unidade:state.unidade,reagente:id}))
    if (!active()) return
    const {reagente:lot,medicoes:rows}=data
    if (inCQ) {
      cq('Scope').textContent=[byId('nativeUnit').selectedOptions[0].text,lot.nome,lot.codigo,lot.fabricante].filter(Boolean).join(' · ')
      cqAdd(panel,'small',[lot.encerrado?'Arquivado':'',lot.recebimento?'Recebido em '+localDate(lot.recebimento):'',
        'Validade '+localDate(lot.prazo)].filter(Boolean).join(' · '))
    }
    if (!rows.length) {
      status.textContent='Nenhuma medição vinculada a este lote.'
      return
    }
    const filters=cqAdd(panel,'div','','cq-grid')
    const search=cqField(filters,'buscaUso','Buscar por área, controle ou rodada','search','',100,false)
    const situation=cqField(filters,'situacaoUso','Situação','select')
    cqSelect(situation,{all:'Todas',active:'Ativas',cancelled:'Anuladas'})
    const list=cqAdd(panel,'div','')
    const footer=cqAdd(panel,'div','','hx-row')
    let page=0
    const previous=cqButton(footer,'Anterior',()=>{page--;render()})
    const position=cqAdd(footer,'small','')
    const next=cqButton(footer,'Próxima',()=>{page++;render()})
    previous.className=next.className='hx-btn'
    function render() {
      list.replaceChildren()
      const query=normalized(search.value.trim())
      const visible=rows.filter(r=>(situation.value==='all' || r.anulada===(situation.value==='cancelled')) &&
        normalized([cqAreas[r.area],r.nome,r.rodada,r.nivel,r.lote].join(' ')).includes(query))
      const cancelled=visible.filter(r=>r.anulada).length
      status.textContent=visible.length?'Ativas '+(visible.length-cancelled)+' · Anuladas '+cancelled:'Nenhuma medição com esses filtros.'
      footer.hidden=visible.length<=10
      previous.disabled=page===0
      next.disabled=(page+1)*10>=visible.length
      position.textContent=(page+1)+' de '+Math.ceil(visible.length/10)
      for (const r of visible.slice(page*10,page*10+10)) {
        const article=cqAdd(list,'article','','lab-line')
        const info=cqAdd(article,'div','')
        cqAdd(info,'strong',cqAreas[r.area]+' · '+r.nome)
        cqAdd(info,'small',[localDate(r.data),r.rodada,r.grupo?'Rodada conjunta':'Individual'].join(' · '))
        cqAdd(info,'small','Controle '+r.nivel+' · Lote '+r.lote)
        cqAdd(info,'small','Versão '+r.revisao+' · '+r.autor)
        cqAdd(article,'span',r.anulada?'Anulada':'Ativa','hx-tag').dataset.state=r.anulada?'warning':'success'
      }
    }
    search.oninput=situation.onchange=()=>{page=0;render()}
    render()
  } catch(err) {
    if (active()) nativeFailure(err,status)
  } finally {
    if (active()) panel.setAttribute('aria-busy','false')
  }
}

function cqGroup(current) {
  const fields=cq('Fields')
  const grid=cqAdd(fields,'div','','cq-grid')
  const dataRodada=cqField(grid,'data','Data','date',current.state.hoje)
  cqField(grid,'rodada','Rodada','text','',48)
  cqLotPicker(current,fields,dataRodada)
  const sets=current.refs.filter(r=>r.ordem===1)
  let choice
  if (sets.length) {
    choice=cqField(fields,'conjunto','Conjunto','select','',0,false)
    if (current.refs.some(r=>!r.conjunto)) choice.add(new Option('Controles avulsos',''))
    for (const r of sets) choice.add(new Option([r.nome,r.fabricante,r.lote,localDate(r.inicio),r.equipamento].filter(Boolean).join(' · '),r.conjunto))
    if (current.ref?.conjunto) choice.value=current.ref.conjunto
  }
  let controlLot
  if (cqActiveArea==='coagulacao') {
    controlLot=cqField(fields,'loteControle','Lote de controle','select')
    for (const lot of new Set(current.refs.map(r=>r.lote))) controlLot.add(new Option(lot,lot))
    if (current.ref) controlLot.value=current.ref.lote
  }
  const hint=cqAdd(fields,'p','')
  if (cqActiveArea==='uroanalise') {
    const reader=cqAdd(fields,'div','')
    reader.id='cqReader'
    cqAdd(reader,'small','Para leitura dupla use uma referência de intervalo em CV (%). A identificação do segundo leitor é declarada, sem assinatura digital.')
    cqField(reader,'segundoAutor','Segundo leitor (opcional)','text','',100,false)
  }
  const items=cqAdd(fields,'div','')
  const render=()=>{
    items.replaceChildren()
    const set=choice?.value || null
    hint.textContent=set?'Registre todos os itens deste conjunto.':'Campos em branco ficam fora do envio.'
    if (cq('Reader')) cq('Reader').hidden=!!set
    for (const r of current.refs.filter(r=>(r.conjunto || null)===set)) {
      if (!r.ativo || (controlLot && r.lote!==controlLot.value)) continue
      const box=cqAdd(items,'fieldset','','cq-set')
      cqAdd(box,'legend',set?r.nivel:cqIdentity(r))
      cqAdd(box,'small',cqParam(r))
      cqField(box,'v'+r.id,'Resultado '+r.medida,r.modo==='texto'?'text':'number','',80,!!set)
      if (r.area==='uroanalise' && r.modo==='intervalo' && r.medida.toUpperCase()==='CV (%)')
        cqField(box,'b'+r.id,'Segunda leitura (opcional)','number','',80,false)
    }
  }
  if (choice) choice.onchange=render
  if (controlLot) controlLot.onchange=render
  render()
  cqField(fields,'nota','Observação da rodada (opcional)','text','',240,false)
}
function cqGroupData(current,data,area) {
  const itens=[]
  for (const r of current.refs) {
    const v=data['v'+r.id], segunda=data['b'+r.id]
    if (v==null || v==='') {
      if (segunda!=null) throw Error('Informe a primeira leitura.')
      continue
    }
    itens.push(r.modo==='texto'?{referencia:r.id,observado:v}:{referencia:r.id,valor:v,segunda})
  }
  if (!itens.length) throw Error('Informe ao menos um resultado.')
  return {area,itens,rodada:data.rodada,data:data.data,reagente:data.reagente||null,nota:data.nota,segundoAutor:data.segundoAutor}
}

async function cqOpenGroup(group) {
  const current=cqState
  const request=cqRequest
  try {
    const items=await api(cqPath('rodada')+'&grupo='+group)
    if (current!==cqState || request!==cqRequest || cq('Dialog').open) return
    cqGroupReview(current,group,items)
  } catch (err) {
    if (current===cqState && request===cqRequest) cqNotice(err.message)
  }
}

function cqGroupReview(current,group,items) {
  const first=items[0]
  const cancelled=items.every(i=>i.anulada)
  const fields=cq('Fields'), form=cq('Form'), submit=cq('Save')
  cq('Heading').textContent=cancelled?'Rodada anulada':'Rodada conjunta'
  cq('Scope').textContent=localDate(first.data)+' · '+first.rodada
  cq('Error').textContent=''
  fields.replaceChildren()
  if (first.loteReagente) cqAdd(fields,'small','Lote de reagente · '+first.loteReagente)
  let motivo,confirmar
  submit.hidden=true
  submit.disabled=cq('Close').disabled=false
  for (const item of items) {
    const ref=current.refs.find(r=>r.id===item.referencia)
    const line=cqAdd(fields,'article','','lab-line')
    const info=cqAdd(line,'div','')
    cqAdd(info,'strong',ref?ref.nome+' · '+ref.nivel:item.referencia)
    cqAdd(info,'small',(item.observado || cqNumber(item.valor))+' '+(ref?.medida || '')+' · Revisão '+item.revisao)
    if (item.segundaLeitura!=null)
      cqAdd(info,'small','Leituras '+cqNumber(item.primeiraLeitura)+' e '+cqNumber(item.segundaLeitura)+' · '+item.segundoAutor)
  }
  if (cancelled) {
    cqAdd(fields,'p','Motivo · '+first.motivo)
    cqAdd(fields,'small','Anulada por '+first.autor+' · '+cqTime(first.instante))
  } else if (cqCan('anular') && !items.some(i=>i.anulada)) {
    cqButton(fields,'Anular rodada',event=>{
      event.currentTarget.remove()
      cqAdd(fields,'p','As '+items.length+' medições serão retiradas dos cálculos e dos próximos relatórios. Os registros anteriores e os PDFs arquivados serão preservados.')
      motivo=cqField(fields,'motivo','Motivo da anulação','text','',240)
      const label=cqAdd(fields,'label','','cq-confirm')
      confirmar=cqAdd(label,'input','')
      confirmar.type='checkbox'
      confirmar.required=true
      cqAdd(label,'span','Confirmo a anulação de toda a rodada.')
      submit.textContent='Confirmar anulação'
      submit.hidden=false
      motivo.focus()
    }).className='cq-danger'
  }
  form.onsubmit=async event=>{
    event.preventDefault()
    if (current!==cqState || !confirmar?.checked || submit.disabled) return
    submit.disabled=cq('Close').disabled=true
    try {
      const result=await api(cqPath('anulacoes-rodada'),{grupo:group,motivo:motivo.value,confirmar:true,
        itens:items.map(i=>({id:i.id,revisao:i.revisao}))})
      if (current!==cqState) return
      cq('Dialog').close()
      await cqLoad(current.selected,'Rodada anulada · '+result.anuladas+' medições preservadas no histórico.')
    } catch (err) {
      if (current===cqState) cq('Error').textContent=err.message
    } finally {
      if (current===cqState) submit.disabled=cq('Close').disabled=false
    }
  }
  cq('Dialog').showModal()
}

function cqEdit(kind,row) {
  const current=cqState
  const {ref,state}=current
  const area=cqActiveArea
  const fields=cq('Fields')
  const submit=cq('Save')
  const tasks={cancel:'Anular medição',exam:'Novo exame',toggle:row?.ativo?'Inativar exame':'Reativar exame',pncq:'Ficha PNCQ',sed:'Nova ficha de sedimento',pdf:'Emitir relatório',bio:'Novo comparativo',set:'Conjunto de controles',group:'Rodada conjunta',ref:'Nova referência',new:'Nova medição',history:'Histórico de alterações',correct:'Corrigir medição',post:'Pós-calibração',import:'Importar medições'}
  fields.replaceChildren()
  cq('Heading').textContent=tasks[kind]
  cq('Scope').textContent=[cqAreas[area],['bio','set','ref','group','sed','pdf','pncq','exam','toggle'].includes(kind)?'':cqIdentity(ref)].filter(Boolean).join(' · ')
  cq('Error').textContent=''
  submit.hidden=kind==='history'
  submit.disabled=cq('Close').disabled=false
  submit.textContent=kind==='import'?'Confirmar importação':'Salvar'
  const grid=()=>cqAdd(fields,'div','','cq-grid')
  const record=row?.atual
  if (record?.loteReagente) cqAdd(fields,'small','Lote de reagente · '+record.loteReagente)
  let imported=[]
  if (kind==='exam') {
    cqField(fields,'nome','Nome do exame')
    cqField(fields,'medida','Unidade de medida (opcional)','text','',24,false)
  } else if (kind==='toggle') {
    cqAdd(fields,'strong',[row.nome,row.medida].filter(Boolean).join(' · '))
    cqAdd(fields,'p',row.ativo?'Novas referências e medições ficarão bloqueadas nesta unidade. O histórico permanece disponível para consulta e correções.':'A equipe poderá voltar a registrar referências e medições deste exame.')
    submit.textContent=tasks.toggle
  } else if (kind==='sed') cqSedForm(fields,state)
  else if (kind==='pdf') {
    submit.textContent='Emitir PDF'
    cqAdd(fields,'p','O PDF inclui todos os registros da área e do período. A emissão ficará disponível para consulta nesta unidade.')
    const group=grid()
    const year=cqField(group,'ano','Ano','number',state.hoje.slice(0,4))
    year.step=1
    year.min=1900
    year.max=9999
    const month=cqField(group,'mes','Período','select','',0,false)
    month.add(new Option('Ano completo',''))
    const names=['Janeiro','Fevereiro','Março','Abril','Maio','Junho','Julho','Agosto','Setembro','Outubro','Novembro','Dezembro']
    names.forEach((name,i)=>month.add(new Option(name,i+1)))
    month.value=String(Number(state.hoje.slice(5,7)))
    const preview=cqButton(fields,'Baixar prévia',async()=>{
      if (!cq('Form').reportValidity() || submit.disabled) return
      preview.disabled=submit.disabled=cq('Close').disabled=true
      cq('Error').textContent=''
      try {
        const blob=await api(cqPath('previa'),{area,ano:year.valueAsNumber,mes:month.value?Number(month.value):null},true)
        if (current===cqState && preview.isConnected) cqSavePdf(blob,'previa-'+area+'.pdf')
      } catch(err) {
        if (current===cqState) nativeFailure(err,cq('Error'))
      } finally {
        if (preview.isConnected) preview.disabled=submit.disabled=cq('Close').disabled=false
      }
    })
  }
  else if (kind==='pncq') cqPncqForm(fields,state)
  else if (kind==='bio') cqBioForm(fields,state)
  else if (kind==='set') cqSetForm(fields,area,state,row)
  else if (kind==='group') cqGroup(current)
  else if (kind==='ref') {
    const group=grid()
    let picker
    if (area==='bioquimica') {
      picker=cqField(group,'exameId','Exame do catálogo','select','',0,false)
      picker.add(new Option('Cadastrar com a referência',''))
      for (const e of current.exams.filter(e=>e.ativo)) picker.add(new Option([e.nome,e.medida].filter(Boolean).join(' · '),e.id))
      picker.value=row?.exameId || ''
    }
    const name=cqField(group,'nome',area==='imunologia'?'Procedimento':'Exame ou parâmetro','text',row?.nome)
    if (area==='hematologia') {
      const options=cqAdd(group,'datalist','')
      options.id='cqAnalytes'
      for (const label of Object.values(cqHematology))
        options.append(new Option(label,label))
      name.setAttribute('list',options.id)
    }
    cqField(group,'nivel','Controle ou nível','text',row?.nivel,60)
    cqField(group,'lote','Lote','text',row?.lote,60)
    cqField(group,'equipamento','Equipamento (opcional)','text',row?.equipamento,100,false)
    cqField(group,'fabricante','Fabricante (opcional)','text',row?.fabricante,100,false)
    let start=state.hoje
    if (row?.exameId && row.fim && row.fim<'9999-12-31')
      start=new Date(Date.parse(row.fim)+86400000).toISOString().slice(0,10)
    cqField(group,'inicio','Início da vigência','date',start)
    cqField(group,'fim','Fim da vigência','date')
    const mode=cqField(group,'modo','Tipo de referência','select')
    cqSelect(mode,cqModes)
    mode.value=row?.modo || ({bioquimica:'desvio',coagulacao:'desvio',imunologia:'texto',uroanalise:'texto'}[area] || 'intervalo')
    const unit=cqField(group,'medida','Unidade de medida (opcional)','text',row?.medida,24,false)
    if (picker) {
      picker.onchange=()=>{
        const e=current.exams.find(exam=>exam.id===picker.value)
        name.readOnly=unit.readOnly=!!e
        name.value=e?.nome || ''
        unit.value=e?.medida || ''
      }
      picker.onchange()
      cqAdd(fields,'small','Para o mesmo exame e nível, inicie a nova vigência após o fim da anterior.')
    }
    const params=grid()
    mode.onchange=()=>{
      params.replaceChildren()
      const controls={desvio:{alvo:'Média alvo',dp:'Desvio padrão',limite:'Limite de CV (%)'},intervalo:{minimo:'Mínimo',maximo:'Máximo'},
        percentual:{alvo:'Alvo',percentual:'Tolerância (%)'},texto:{esperado:'Resultado esperado'}}
      for (const [key,label] of Object.entries(controls[mode.value]))
        cqField(params,key,label,key==='esperado'?'text':'number',row?.[key],80)
    }
    mode.onchange()
    cqAdd(fields,'small','Uma nova referência inicia uma série independente e preserva a anterior.')
  } else if (kind==='cancel') {
    cqAdd(fields,'strong',localDate(record.data)+' · '+record.rodada+' · '+(record.observado || cqNumber(record.valor)+' '+ref.medida))
    cqAdd(fields,'p','A medição sairá dos cálculos, das exportações e dos próximos relatórios. O histórico e os PDFs já emitidos serão preservados.')
    cqField(fields,'motivo','Motivo da anulação','text','',240)
    const label=cqAdd(fields,'label','','cq-confirm')
    const check=cqAdd(label,'input','')
    check.type='checkbox'
    check.name='confirmar'
    check.required=true
    cqAdd(label,'span','Confirmo a anulação definitiva desta medição.')
    submit.textContent='Anular medição'
  } else if (kind==='history') {
    for (const version of row.historico.slice().reverse()) {
      const line=cqAdd(fields,'article','','lab-line')
      const label=cqAdd(line,'div','')
      cqAdd(label,'strong','Versão '+version.revisao+' · '+(version.observado || cqNumber(version.valor)))
      if (version.anulada) cqAdd(label,'span','Anulada','hx-tag').dataset.state='error'
      if (version.importacaoId) cqAdd(label,'small','Envio '+version.importacaoId.slice(0,8))
      cqAdd(label,'small',version.autor+' · '+cqTime(version.instante))
      if (version.sinaisGravados!=null) cqAdd(label,'small',version.sinaisGravados.split(',').join(' · ') || 'Sem sinal')
      if (version.posData) cqAdd(label,'p',cqPost(version,version.posCv<=(version.cvLimite??ref.limite)?'APROVADO':'REPROVADO'))
      if (version.motivo) cqAdd(label,'p','Motivo · '+version.motivo)
      if (version.nota) cqAdd(label,'p',version.nota)
    }
  } else if (kind==='import') {
    submit.disabled=true
    cqAdd(fields,'p','Arquivo UTF-8 com até 500 linhas. Use ponto e vírgula para separar campos e datas no formato AAAA-MM-DD.')
    if(ref.exameId) cqAdd(fields,'small','Informe cv_limite em % e, na repetição, preencha justificativa.')
    cqButton(fields,'Baixar modelo',()=>cqDownload([ref.exameId?['data','rodada','resultado','nota','cv_limite','justificativa']:['data','rodada','resultado','nota']],'modelo-cq.csv'))
    const input=cqField(fields,'arquivo','Arquivo CSV','file')
    input.accept='.csv,text/csv'
    const check=cqAdd(fields,'div','','ia-previa')
    check.setAttribute('role','status')
    const preview=cqAdd(fields,'div','','cq-preview')
    let seq=0
    input.onchange=async()=>{
      const index=++seq
      imported=[]
      check.replaceChildren()
      preview.replaceChildren()
      submit.disabled=true
      cq('Error').textContent=''
      const file=input.files[0]
      if (!file) return
      try {
        if (file.size>500000) throw Error('Arquivo maior que 500 kB.')
        const text=await file.text()
        if (index!==seq || !preview.isConnected) return
        imported=cqParse(text,ref)
        cqAdd(preview,'strong',imported.length+' registros para conferir')
        for (const l of imported) cqAdd(preview,'p',localDate(l.data)+' · '+l.rodada+' · '+(l.observado || cqNumber(l.valor))+ (l.cvLimite!=null?' · CV limite '+cqNumber(l.cvLimite)+'%':'')+' · '+l.nota)
        check.textContent='Conferindo o lote com a referência…'
        const active=()=>index===seq && check.isConnected && current===cqState && cq('Dialog').open
        try {
          const result=await api(labsPath()+'assistente/validar-lote',{unidade:state.unidade,referencia:ref.id,linhas:imported})
          if (!active()) return
          triagem.previa(check,result)
          submit.disabled=result.erros>0
        } catch (err) {
          if (!active()) return
          if (!err.status || err.status>=500) {
            check.textContent='Conferência indisponível. Revise o CSV manualmente antes de confirmar.'
            submit.disabled=false
          } else check.textContent=err.message
        }
      } catch (err) { if (preview.isConnected && index===seq) cq('Error').textContent=err.message }
    }
  } else {
    if (kind==='new') {
      const group=grid()
      cqWarnings(fields,ref,state.hoje)
      const date=cqField(group,'data','Data','date',state.hoje)
      date.min=ref.inicio
      date.max=ref.fim<state.hoje?ref.fim:state.hoje
      cqField(group,'rodada','Identificador da rodada','text','',48)
      cqLotPicker(current,fields,date)
    } else cqAdd(fields,'p',localDate(record.data)+' · '+record.rodada+' · Valor anterior '+(record.observado || cqNumber(record.valor)))
    if (kind==='correct' && record.posData)
      cqAdd(fields,'p','Ao alterar o valor original, o pós-calibração anterior ficará apenas no histórico. A pendência será recalculada.')
    if (kind==='post') {
      cqField(fields,'posData','Data pós-calibração','date',state.hoje)
      cqField(fields,'posValor','Valor pós-calibração','number')
    } else {
      if (ref.modo==='texto') cqField(fields,'observado','Resultado observado','text',record?.observado,80)
      else cqField(fields,'valor','Valor medido '+ref.medida,'number',record?.valor)
      if (ref.exameId && ref.modo==='desvio') cqField(fields,'cvLimite','CV limite (%)','number',record?.cvLimite).min=0
      cqField(fields,'nota','Observação (opcional)','text',record?.nota,240,false)
    }
    if (record) cqField(fields,'motivo','Motivo da alteração','text','',240)
  }
  cq('Form').onsubmit=async e=>{
    e.preventDefault()
    if (submit.disabled || submit.hidden || current!==cqState) return
    const data=Object.fromEntries(new FormData(e.currentTarget))
    for (const input of fields.querySelectorAll('input[type=number]:enabled')) data[input.name]=input.value===''?undefined:input.valueAsNumber
    const urls={cancel:'anulacoes',exam:'exames',toggle:'situacao-exame',pdf:'relatorios',sed:'sedimentos',pncq:'pncq',bio:'comparativos',set:'conjuntos',
      group:'rodadas',ref:'referencias',correct:'revisoes',post:'revisoes'}
    const url=urls[kind] || 'registros'
    let group,body
    try {
      if (kind==='exam') body=data
      else if (kind==='toggle') body={id:row.id,revisao:row.revisao,ativo:!row.ativo}
      else if (kind==='group') body=group=cqGroupData(current,data,area)
      else if (kind==='bio') body=cqBioData(data)
      else if (kind==='set') body=cqSetData(fields,data,area)
      else if (kind==='pdf') body={area,ano:data.ano,mes:data.mes?Number(data.mes):null}
      else if (kind==='sed') body=cqSedData(data)
      else if (kind==='pncq') body=cqPncqData(data)
      else if (kind==='ref') body={...data,area,exameId:data.exameId || undefined}
      else if (kind==='cancel') body={referencia:ref.id,id:record.id,revisao:record.revisao,motivo:data.motivo,confirmar:data.confirmar==='on'}
      else if (record) body={...data,referencia:ref.id,id:record.id,revisao:record.revisao}
      else if (kind==='import') body={referencia:ref.id,linhas:imported,arquivo:data.arquivo.name}
      else {
        const {reagente,...linha}=data
        body={referencia:ref.id,linhas:[linha],reagente:reagente||null}
      }
    } catch (err) { cq('Error').textContent=err.message; return }
    submit.disabled=cq('Close').disabled=true
    try {
      const result=await api(cqPath(url),body)
      if (current!==cqState) return
      cq('Dialog').close()
      if (kind==='exam' || kind==='toggle') {
        await cqLoad(null,kind==='exam'?'Exame cadastrado.':result.ativo?'Exame reativado.':'Exame inativado.')
        return
      }
      if (kind!=='pdf' && (result.id || group)) current.selected=result.id || group.itens[0].referencia
      if (kind==='ref' && cqTab==='exames') {
        cqSwitch('medicoes')
        return
      }
      const savedDate=data.dataBio || data.data
      if (savedDate && (savedDate<cq('From').value || (cq('To').value && savedDate>cq('To').value)))
        cq('From').value=cq('To').value=''
      if (kind==='pdf') await cqLoad(null,'Relatório emitido. Use Baixar PDF para abrir a cópia arquivada.')
      else if (kind==='cancel') await cqLoad(ref.id,'Medição anulada. Consulte o histórico em Medições anuladas.')
      else if (kind==='import') await cqLoad(ref.id,'Envio '+result.importacaoId.slice(0,8)+' concluído. Consulte a aba Importações.')
      else await cqLoad(result.id || group?.itens[0].referencia || ref?.id,'Alteração registrada.')
    } catch (err) {
      if (current===cqState) nativeFailure(err,cq('Error'))
    } finally {
      if (current===cqState) submit.disabled=cq('Close').disabled=false
    }
  }
  cq('Dialog').showModal()
  fields.querySelector('input')?.focus()
}

function cqParse(text,ref) {
  const lines=text.replace(/^\uFEFF/,'').trim().split(/\r?\n/)
  if (lines.shift().trim().toLowerCase()!==(ref.exameId?'data;rodada;resultado;nota;cv_limite;justificativa':'data;rodada;resultado;nota') || !lines.length || lines.length>500)
    throw Error('Confira o cabeçalho do modelo e a quantidade de registros.')
  const seen=new Set(),issues=[]
  const rows=lines.map((line,i)=>{
    const parts=line.split(';').map(x=>x.trim())
    const [data,rodada,value='',nota]=parts
    const key=data+'|'+rodada?.toLowerCase()
    const date=new Date(data+'T00:00:00Z')
    if (parts.length!==(ref.exameId?6:4) || !rodada || !value || !Number.isFinite(date.getTime()) ||
        date.toISOString().slice(0,10)!==data || seen.has(key)) issues.push('Linha '+(i+2)+(seen.has(key)?' · rodada repetida.':' · confira data, rodada e campos.'))
    seen.add(key)
    if (ref.modo==='texto') return {data,rodada,observado:value,nota}
    if (!/^-?\d+([.,]\d{1,8})?$/.test(value)) issues.push('Linha '+(i+2)+' · número inválido.')
    if(ref.exameId && !/^\d+([.,]\d{1,8})?$/.test(parts[4]||'')) issues.push('Linha '+(i+2)+' · CV limite inválido.')
    return {data,rodada,valor:Number(value.replace(',','.')),nota,cvLimite:ref.exameId?Number(parts[4]?.replace(',','.')):undefined,repeticao:parts[5]}
  })
  if (issues.length) throw Error(issues.slice(0,10).join(' ')+(issues.length>10?' Mais '+(issues.length-10)+' problemas.':''))
  return rows
}
function cqDownload(rows,name) {
  const csv=rows.map(row=>row.map(value=>{
    let s=String(value??'')
    if (typeof value==='string' && /^[=+@\-\t\r]/.test(s)) s="'"+s
    return /[";\n\r]/.test(s)?'"'+s.replaceAll('"','""')+'"':s
  }).join(';')).join('\r\n')
  const link=document.createElement('a')
  link.href=URL.createObjectURL(new Blob(['\uFEFF',csv],{type:'text/csv;charset=UTF-8'}))
  link.download=name
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),30000)
}
cq('Export').onclick=()=>{
  if (['area','bio','sed'].includes(cqTab)) return cqState.downloadArea()
  const {ref,series}=cqState
  const head=['Grupo','Lote de reagente','Leitura 1','Leitura 2','Segundo leitor','Área','Referência','Nome','Controle','Lote','Equipamento','Data','Rodada','Resultado','Unidade','Z','Variação (%)','Sinais','Pendência','Pós-calibração','Data pós','CV pós (%)','Situação do pós','Versão','Autor','Observação','CV limite (%)']
  const rows=series.resultados.map(x=>{
    const a=x.atual
    return [a.grupo,a.loteReagente,a.primeiraLeitura,a.segundaLeitura,a.segundoAutor,cqAreas[ref.area],ref.id,ref.nome,ref.nivel,ref.lote,ref.equipamento,a.data,a.rodada,
      a.observado||a.valor,ref.medida,x.z,x.variacao,x.sinais.join(', '),x.pendente?'Sim':'Não',a.posValor,a.posData,a.posCv,x.posStatus,a.revisao,a.autor,a.nota,a.cvLimite]
  })
  cqDownload([head,...rows],'cq-'+ref.area+'.csv')
}
cq('Import').onclick=()=>cqEdit('import')
cq('Close').onclick=()=>cq('Dialog').close()
cq('Dialog').oncancel=e=>{ if (cq('Close').disabled) e.preventDefault() }

cq('From').onchange=cq('To').onchange=()=>cqLoad(cqState.ref?.id)
cq('Print').onclick=()=>window.print()
cq('Group').onclick=()=>cqPrepareEntry('group')
cq('Set').onclick=()=>cqEdit('set')
function cqStockEnabled() {
  return document.querySelector('#labsNav [data-view="reagentes"]')?.hidden===false
}

async function cqPrepareEntry(kind) {
  const current=cqState
  const rev=cqRequest
  try {
    const lots=cqStockEnabled()?await api(cqPath('reagentes')):null
    if (current!==cqState || rev!==cqRequest || cq('Dialog').open) return
    current.stock=lots
    cqEdit(kind)
  } catch(err) {
    if (current===cqState && rev===cqRequest) nativeFailure(err,byId('nativeNotice'))
  }
}

function cqSetForm(fields,area,state,row) {
  const uro=area==='uroanalise'
  const grid=cqAdd(fields,'div','','cq-grid')
  cqField(grid,'nome',uro?'Identificação da tira':'Procedimento','text',row?.nome)
  cqField(grid,'fabricante','Fabricante','text',row?.fabricante)
  cqField(grid,'lote','Lote do controle','text',row?.lote,60)
  cqField(grid,'equipamento','Equipamento (opcional)','text',row?.equipamento,100,false)
  cqField(grid,'inicio','Início da vigência','date',state.hoje)
  cqField(grid,'fim','Validade','date')
  const list=cqAdd(fields,'div','')
  let index=0
  function add(item={}) {
    const i=++index
    const box=cqAdd(list,'fieldset','','cq-set')
    box.dataset.index=i
    const head=cqAdd(box,'div','','split')
    cqAdd(head,'strong',item.modo==='intervalo'?'Intervalo':'Controle qualitativo')
    cqButton(head,'Remover',()=>box.remove())
    cqField(box,'nivel'+i,uro?'Parâmetro':'Nome do controle','text',item.nivel,60)
    if (item.modo==='intervalo') {
      const pair=cqAdd(box,'div','','cq-grid')
      cqField(pair,'minimo'+i,'Mínimo','number',item.minimo)
      cqField(pair,'maximo'+i,'Máximo','number',item.maximo)
    } else cqField(box,'esperado'+i,'Resultado esperado','text',item.esperado,80)
  }
  if (row) cqState.refs.filter(r=>r.conjunto===row.conjunto).forEach(add)
  else add()
  cqButton(fields,'Adicionar controle',()=>add())
  if (uro) cqButton(fields,'Adicionar intervalo',()=>add({modo:'intervalo'}))
}
function cqSetData(fields,data,area) {
  const {nome,fabricante,lote,equipamento,inicio,fim}=data
  const itens=Array.from(fields.querySelectorAll('fieldset[data-index]'),box=>{
    const i=box.dataset.index
    return {nivel:data['nivel'+i],esperado:data['esperado'+i],minimo:data['minimo'+i],maximo:data['maximo'+i]}
  })
  return {nome,fabricante,lote,equipamento,inicio,fim,area,itens}
}

function cqAreaReport(current,rows,area) {
  const root=cq('Content')
  root.replaceChildren()
  const refs=new Map(current.refs.map(r=>[r.id,r]))
  if (rows.some(row=>!refs.has(row.referencia))) throw Error('Os controles mudaram. Atualize o histórico.')
  const period=[cq('From').value && 'de '+localDate(cq('From').value),
    cq('To').value && 'até '+localDate(cq('To').value)].filter(Boolean).join(' ')
  cqAdd(cq('Summary'),'strong',cqAreas[area]+' · '+(period || 'Todo o histórico'))
  cqAdd(cq('Summary'),'small',byId('company').textContent)
  const filters=cqAdd(root,'div','','cq-grid cq-report-filters')
  const search=cqField(filters,'buscar','Buscar por controle, rodada ou lote','search','',100,false)
  const status=cqField(filters,'status','Sinais','select')
  cqSelect(status,{all:'Todos',signal:'Com sinal',clear:'Sem sinal'})
  const description=cqAdd(root,'p','','cq-print')
  const stats=cqAdd(root,'div','','cq-stats')
  const list=cqAdd(root,'div','')
  const normalize=s=>s.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase()
  let selected=[]
  function render() {
    const term=normalize(search.value.trim())
    description.textContent=[status.selectedOptions[0].textContent,search.value.trim()].filter(Boolean).join(' · ')
    selected=rows.filter(({atual:a,referencia,sinais})=>{
      const r=refs.get(referencia)
      return (status.value==='all' || (status.value==='signal')===!!sinais.length) &&
        normalize([cqIdentity(r),r.fabricante,a.rodada,a.loteReagente].join(' ')).includes(term)
    })
    cq('Print').hidden=cq('Export').hidden=!selected.length
    stats.replaceChildren()
    list.replaceChildren()
    const groups=new Map()
    for (const row of selected) {
      const key=row.atual.grupo || row.atual.id
      if (!groups.has(key)) groups.set(key,[])
      groups.get(key).push(row)
    }
    for (const [label,value] of [['Medições',selected.length],['Com sinal',selected.filter(x=>x.sinais.length).length],
        ['Controles',new Set(selected.map(x=>x.referencia)).size]]) {
      const block=cqAdd(stats,'div','')
      cqAdd(block,'span',label)
      cqAdd(block,'strong',value)
    }
    if (!selected.length) cqAdd(list,'p','Nenhuma medição para os filtros escolhidos.')
    for (const group of groups.values()) {
      const first=group[0].atual
      const panel=cqAdd(list,'section','','hx-panel')
      cqAdd(panel,'h2',localDate(first.data)+' · '+first.rodada)
      cqLotLink(panel,first)
      if (first.grupo) cqButton(panel,'Ver rodada completa',()=>cqOpenGroup(first.grupo))
      for (const {atual:a,referencia,sinais,posStatus} of group) {
        const r=refs.get(referencia)
        const line=cqAdd(panel,'article','','lab-line')
        const info=cqAdd(line,'div','')
        cqAdd(info,'strong',r.nome+' · '+r.nivel)
        cqAdd(info,'small',[r.fabricante,r.lote,r.equipamento].filter(Boolean).join(' · '))
        cqAdd(info,'small',a.autor+' · Versão '+a.revisao)
        const result=cqAdd(line,'div','')
        cqAdd(result,'strong',a.observado || cqNumber(a.valor)+' '+r.medida)
        cqAdd(result,'small',cqParam(r))
        if (a.posData) cqAdd(result,'small',cqPost(a,posStatus))
        const tag=cqAdd(line,'span',sinais.join(' · ') || 'Sem sinal','hx-tag')
        tag.dataset.state=sinais.length?'warning':'success'
        cqButton(line,'Ver série',()=>{current.selected=r.id; cqSwitch(area==='bioquimica'?'serie':'medicoes')})
      }
    }
  }
  current.downloadArea=()=>{
    const header=['Área','Data','Rodada','Grupo','Procedimento','Controle','Fabricante','Lote','Validade','Equipamento',
      'Referência','Resultado','Unidade','Sinais','Pós-calibração','Data pós','CV pós (%)','Situação do pós','Lote de reagente','Autor','Revisão','Observação','CV limite (%)']
    const data=selected.map(({atual:a,referencia,sinais,posStatus})=>{
      const r=refs.get(referencia)
      return [cqAreas[area],a.data,a.rodada,a.grupo,r.nome,r.nivel,r.fabricante,r.lote,r.fim,r.equipamento,
        cqParam(r),a.observado || a.valor,r.medida,sinais.join(', '),a.posValor,a.posData,a.posCv,posStatus,a.loteReagente,a.autor,a.revisao,a.nota,a.cvLimite]
    })
    cqDownload([header,...data],'historico-'+area+'.csv')
  }
  search.oninput=status.onchange=render
  render()
}

const cqHematology={RBC:'Hemácias (RBC)',HCT:'Hematócrito (HCT)',HGB:'Hemoglobina (HGB)',
  WBC:'Leucócitos (WBC)',PLT:'Plaquetas (PLT)',RDW:'RDW',VPM:'VPM'}
const cqBioModes={bio:'Bio',intervalo:'Intervalo',porcentagem:'Porcentagem'}

function cqBioForm(fields,state) {
  const head=cqAdd(fields,'div','','cq-grid')
  cqField(head,'dataBio','Data Bio','date',state.hoje)
  cqField(head,'dataPad','Data padrão (opcional)','date','',0,false)
  cqField(head,'registroBio','Registro Bio (opcional)','text','',80,false)
  cqField(head,'registroPad','Registro padrão (opcional)','text','',80,false)
  const mode=cqField(fields,'modo','Modo de controle','select')
  cqSelect(mode,cqBioModes)
  cqAdd(fields,'p','Preencha somente os analitos do comparativo. Deixe os demais em branco.')
  for (const [code,title] of Object.entries(cqHematology)) {
    const box=cqAdd(fields,'fieldset','','cq-set')
    cqAdd(box,'legend',title)
    const pair=cqAdd(box,'div','','cq-grid')
    cqField(pair,'bio'+code,'Bio','number','',0,false)
    cqField(pair,'pad'+code,'Padrão','number','',0,false)
    for (const [kind,label] of [['minimo','Mínimo'],['maximo','Máximo'],['percentual','Percentual (%)']]) {
      const field=cqField(pair,kind+code,label,'number','',0,false)
      field.dataset.mode=kind==='percentual'?'porcentagem':'intervalo'
    }
  }
  mode.onchange=()=>{
    for (const field of fields.querySelectorAll('[data-mode]'))
      field.parentElement.hidden=field.disabled=field.dataset.mode!==mode.value
  }
  mode.onchange()
}
function cqBioData(data) {
  const {dataBio,dataPad,registroBio,registroPad,modo}=data
  const itens=[]
  for (const analito of Object.keys(cqHematology)) {
    const item={analito}
    for (const key of ['bio','pad','minimo','maximo','percentual'])
      if (data[key+analito]!=null) item[key]=data[key+analito]
    if (Object.keys(item).length>1) itens.push(item)
  }
  return {dataBio,dataPad:dataPad || null,registroBio,registroPad,modo,itens}
}
function cqBioReport(current,rows) {
  const root=cq('Content')
  root.replaceChildren()
  cq('Create').hidden=!cqCan('registrar')
  cq('Create').textContent='+ Novo comparativo'
  cq('Create').onclick=()=>cqEdit('bio')
  cq('Print').hidden=cq('Export').hidden=!rows.length
  cqAdd(cq('Summary'),'strong','Hematologia · Bio × Controle Interno')
  const period=[cq('From').value && 'de '+localDate(cq('From').value),cq('To').value && 'até '+localDate(cq('To').value)]
  cqAdd(cq('Summary'),'small',byId('company').textContent+' · '+(period.filter(Boolean).join(' ') || 'Todo o histórico'))
  if (!rows.length) cqAdd(root,'p','Nenhuma ficha comparativa neste período.')
  let panel,last
  for (const row of rows) {
    if (row.ficha!==last) {
      last=row.ficha
      panel=cqAdd(root,'section','','hx-panel')
      cqAdd(panel,'h2',[localDate(row.dataBio),row.registroBio,cqBioModes[row.modo]].filter(Boolean).join(' · '))
      cqAdd(panel,'small',[row.dataPad && 'Padrão em '+localDate(row.dataPad),row.registroPad,row.autor,cqTime(row.criadoEm)].filter(Boolean).join(' · '))
    }
    const line=cqAdd(panel,'article','','lab-line')
    cqAdd(line,'strong',cqHematology[row.analito])
    cqAdd(line,'span','Bio '+cqNumber(row.bio)+' · Padrão '+cqNumber(row.pad))
    if (row.modo==='intervalo') cqAdd(line,'span',cqNumber(row.minimo)+' a '+cqNumber(row.maximo))
    if (row.modo==='porcentagem') cqAdd(line,'span',cqNumber(row.percentual)+'%')
  }
  current.downloadArea=()=>cqDownload([['Ficha','Data Bio','Registro Bio','Data padrão','Registro padrão','Modo','Analito',
    'Bio','Padrão','Mínimo','Máximo','Percentual','Autor','Criação'],...rows.map(r=>[r.ficha,r.dataBio,r.registroBio,r.dataPad,
    r.registroPad,cqBioModes[r.modo],r.analito,r.bio,r.pad,r.minimo,r.maximo,r.percentual,r.autor,r.criadoEm])],'comparativos.csv')
}

const cqPncqItems={atividade:'TP · Atividade (%)',inr:'TP · INR',ttpa:'TTPa · Tempo (s)',fibrinogenio:'Fibrinogênio (g/L) · opcional'}
cq('Pncq').onclick=()=>cqEdit('pncq')
function cqPncqForm(fields,state) {
  const grid=cqAdd(fields,'div','','cq-grid')
  cqField(grid,'lote','Lote de controle','text','',60)
  cqField(grid,'nivel','Nível','text','Normal',60)
  cqField(grid,'fabricante','Fabricante','text','PNCQ')
  cqField(grid,'equipamento','Equipamento','text','Coagulômetro')
  cqField(grid,'inicio','Início da vigência','date',state.hoje)
  cqField(grid,'fim','Validade','date')
  cqAdd(fields,'p','O lote cria uma referência por exame. Limite de CV do modelo LabBio · 15%.')
  for (const [key,title] of Object.entries(cqPncqItems)) {
    const box=cqAdd(fields,'fieldset','','cq-set')
    cqAdd(box,'legend',title)
    const pair=cqAdd(box,'div','','cq-grid')
    const required=key!=='fibrinogenio'
    const mean=cqField(pair,key+'Media','Média','number','',0,required)
    const sd=cqField(pair,key+'Dp','Desvio padrão','number','',0,required)
    const hint=cqAdd(box,'small','')
    mean.oninput=sd.oninput=()=>{
      const m=mean.valueAsNumber,d=sd.valueAsNumber
      hint.textContent=Number.isFinite(m) && d>0?'Intervalo ±2 DP · '+cqNumber(m-2*d)+' a '+cqNumber(m+2*d):''
    }
  }
}
function cqPncqData(data) {
  const {lote,nivel,fabricante,equipamento,inicio,fim}=data
  const body={lote,nivel,fabricante,equipamento,inicio,fim}
  for (const key of Object.keys(cqPncqItems)) {
    const media=data[key+'Media'],dp=data[key+'Dp']
    if (key==='fibrinogenio' && media==null && dp==null) continue
    if (media==null || !(dp>0)) throw Error('Confira a média e o desvio padrão de '+cqPncqItems[key]+'.')
    body[key]={media,dp}
  }
  return body
}

const cqSedItems={leucocitos:'Leucócitos',hemacias:'Hemácias',bacterias:'Bactérias',epiteliais:'Células epiteliais',
  muco:'Filamentos de muco',cristais:'Cristais',outros:'Outros'}
function cqSedForm(fields,state) {
  const top=cqAdd(fields,'div','','cq-grid')
  cqField(top,'data','Data','date',state.hoje)
  cqField(top,'codigo','Código fictício da amostra','text','',60)
  cqField(top,'primeiro','Analista A')
  cqField(top,'segundo','Analista B')
  cqField(fields,'limite','Limite de CV (%)','number',20)
  cqAdd(fields,'small','Identificação declarada dos analistas. A autoria do registro vem da sessão.')
  for (const [key,title] of Object.entries(cqSedItems)) {
    const pair=cqAdd(fields,'fieldset','','cq-set')
    cqAdd(pair,'legend',title)
    const grid=cqAdd(pair,'div','','cq-grid')
    const numeric=key==='leucocitos' || key==='hemacias'
    for (const side of ['a','b']) {
      const input=cqField(grid,key+side,'Analista '+side.toUpperCase(),numeric?'number':'text','',80)
      if (numeric) input.min=0
    }
  }
  cqField(fields,'acao','Ação corretiva (obrigatória se houver divergência)','text','',500,false)
  cqField(fields,'nota','Observações (opcional)','text','',500,false)
}
function cqSedData(data) {
  const {data:date,codigo,primeiro,segundo,limite,acao,nota}=data
  const values=side=>Object.fromEntries(Object.keys(cqSedItems).map(k=>[k,data[k+side]]))
  return {data:date,codigo,primeiro,segundo,limite,acao,nota,a:values('a'),b:values('b')}
}
function cqSediments(current,rows) {
  const root=cq('Content')
  root.replaceChildren()
  cq('Create').hidden=!cqCan('registrar')
  cq('Create').textContent='+ Nova ficha'
  cq('Create').onclick=()=>cqEdit('sed')
  cq('Export').hidden=!rows.length
  cqAdd(cq('Summary'),'strong','Sedimento · '+rows.length+(rows.length===1?' ficha':' fichas'))
  cqAdd(cq('Summary'),'small','Leituras pareadas com identificação declarada')
  if (!rows.length) cqAdd(root,'p','Nenhuma ficha de sedimento neste período.')
  for (const s of rows) {
    const box=cqAdd(root,'section','','hx-panel')
    cqAdd(box,'h2',localDate(s.data)+' · '+s.codigo)
    cqAdd(box,'p','A · '+s.primeiro+'   /   B · '+s.segundo+'   /   Limite de CV '+cqNumber(s.limite)+'%')
    for (const i of s.itens) {
      const line=cqAdd(box,'article','','lab-line')
      cqAdd(line,'strong',i.nome)
      const values=cqAdd(line,'div','')
      cqAdd(values,'span','A · '+i.a+'   /   B · '+i.b)
      if (i.cv!=null) cqAdd(values,'small','CV '+cqNumber(i.cv)+'%')
      const badge=cqAdd(line,'span',i.divergente?'Divergência':'Sem divergência','hx-tag')
      badge.dataset.state=i.divergente?'warning':'success'
    }
    if (s.acao) cqAdd(box,'p','Ação corretiva · '+s.acao)
    if (s.nota) cqAdd(box,'p','Observações · '+s.nota)
    cqAdd(box,'small',s.autor+' · '+cqTime(s.criadoEm))
  }
  current.downloadArea=()=>cqDownload([['Data','Código','Parâmetro','Analista A','A','Analista B','B',
    'CV (%)','Limite (%)','Divergência','Ação corretiva','Notas','Autor'],...rows.flatMap(s=>s.itens.map(i=>[
    s.data,s.codigo,i.nome,s.primeiro,i.a,s.segundo,i.b,i.cv,s.limite,i.divergente?'Sim':'Não',s.acao,s.nota,s.autor]))],'sedimento.csv')
}

function cqSavePdf(blob,name) {
  const link=document.createElement('a')
  link.href=URL.createObjectURL(blob)
  link.download=name
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),30000)
}

function cqReports(current,panel,area) {
  const root=cq('Content')
  root.replaceChildren()
  cq('Create').hidden=!cqCan('registrar')
  cq('Create').textContent='+ Emitir relatório'
  cq('Create').onclick=()=>cqEdit('pdf')
  cqAdd(cq('Summary'),'strong','Relatórios de '+cqAreas[area])
  cqAdd(cq('Summary'),'small','Ensaio local · Sem validade oficial')
  if (!panel.fichas.length) {
    cqAdd(root,'p','Nenhum PDF emitido nesta área. Selecione o mês ou o ano ao emitir.')
    return
  }
  const stats=cqAdd(root,'div','','cq-stats')
  for (const [label,state] of [['Emissões',null],['Aguardando assinatura','Pendente'],['Assinadas','Assinado'],['Canceladas','Cancelado']]) {
    const block=cqAdd(stats,'div','')
    cqAdd(block,'span',label)
    cqAdd(block,'strong',panel.fichas.filter(f=>!state || f.estado===state).length)
  }
  const filters=cqAdd(root,'div','','cq-grid')
  const term=cqField(filters,'busca','Buscar por autor, etiqueta ou código','search','',100,false)
  const state=cqField(filters,'estado','Situação','select')
  cqSelect(state,{all:'Todas',Pendente:'Aguardando assinatura',Assinado:'Assinado',Cancelado:'Cancelado'})
  const list=cqAdd(root,'div','')
  const render=()=>{
    list.replaceChildren()
    for (const f of panel.fichas) {
      const row=f.documento
      const text=[row.autor,row.id,f.etiqueta,...f.eventos.map(e=>e.nome+' '+e.autor)].join(' ')
      if ((state.value!=='all' && state.value!==f.estado) || !text.toLowerCase().includes(term.value.trim().toLowerCase())) continue
      const card=cqAdd(list,'article','','hx-panel cq-document')
      const head=cqAdd(card,'div','','split')
      cqAdd(head,'h2',localDate(row.inicio)+' a '+localDate(row.fim))
      const badge=cqAdd(head,'span',f.integro?f.estado:'Verificar integridade','hx-tag')
      badge.dataset.state=!f.integro || f.estado==='Cancelado'?'danger':f.estado==='Assinado'?'success':'warning'
      const details=cqAdd(card,'div','')
      cqAdd(details,'small',[row.unidade,row.autor,cqTime(row.criadoEm),f.etiqueta].join(' · '))
      cqAdd(details,'small',row.id)
      const last=f.eventos.at(-1)
      if (last) cqAdd(details,'p',cqActionNames[last.acao]+' · '+last.nome+' · '+cqTime(last.criadoEm))
      const line=cqAdd(card,'div','','lab-actions')
      if (f.integro && f.estado!=='Cancelado') {
        if (panel.podeAssinar && f.estado==='Pendente') cqButton(line,'Assinar',()=>cqManage(current,panel,f,'assinar')).className='primary'
        if (panel.podeAssinar) cqButton(line,'Etiqueta',()=>cqManage(current,panel,f,'classificar'))
      }
      const button=cqButton(line,f.estado==='Cancelado'?'Original cancelado':'Baixar PDF',async()=>{
        button.disabled=true
        try {
          const blob=await api(cqPath('arquivo')+'&id='+row.id,undefined,true)
          if (current!==cqState || !button.isConnected) return
          cqSavePdf(blob,'cq-'+area+'-'+row.id+'.pdf')
        } catch(err) {
          if (current===cqState) nativeFailure(err,cq('Content'))
        } finally { button.disabled=false }
      })
      const file=cqAdd(details,'input','')
      file.type='file'
      file.hidden=true
      file.accept='application/pdf'
      const status=cqAdd(details,'small','')
      status.setAttribute('role','status')
      const check=cqButton(line,'Conferir arquivo',()=>file.click())
      file.onchange=async()=>{
        const local=file.files[0]
        if (!local) return
        check.disabled=true
        status.textContent='Conferindo…'
        try {
          const stored=await api(cqPath('arquivo')+'&id='+row.id,undefined,true)
          if (current!==cqState || !file.isConnected) return
          let same=local.size===stored.size
          if (same) {
            const original=new Uint8Array(await stored.arrayBuffer())
            same=new Uint8Array(await local.arrayBuffer()).every((byte,i)=>original[i]===byte)
          }
          status.textContent=same?'Arquivo idêntico à emissão arquivada.':'O arquivo difere desta emissão.'
          if (f.estado==='Cancelado') status.textContent+=' Emissão cancelada.'
        } catch(err) {
          status.textContent='Não foi possível conferir o arquivo.'
        } finally { file.value=''; check.disabled=false }
      }
      if (last && f.integro) {
        const receipt=cqButton(line,'Comprovante',async()=>{
          receipt.disabled=true
          try {
            const blob=await api(cqPath('comprovante')+'&id='+row.id,undefined,true)
            if (current===cqState && receipt.isConnected) cqSavePdf(blob,'historico-'+row.id+'.pdf')
          } catch(err) { if (current===cqState) nativeFailure(err,status) }
          finally { receipt.disabled=false }
        })
      }
      if (panel.podeCancelar && f.integro && f.estado!=='Cancelado')
        cqButton(line,'Cancelar emissão',()=>cqManage(current,panel,f,'cancelar'))
      const history=cqAdd(card,'details','')
      cqAdd(history,'summary','Histórico e identificação do arquivo')
      cqAdd(history,'small','SHA-256 · '+row.resumo)
      cqAdd(history,'p','Emissão · '+row.autor+' · '+cqTime(row.criadoEm))
      for (const e of f.eventos) {
        cqAdd(history,'strong',cqActionNames[e.acao]+' · '+cqTime(e.criadoEm))
        cqAdd(history,'small',e.nome+' · '+e.autor+' · '+roles[e.papel])
        cqAdd(history,'p',e.detalhe)
      }
    }
    if (!list.childElementCount) cqAdd(list,'p','Nenhuma emissão encontrada para esses filtros.')
  }
  term.oninput=state.onchange=render
  render()
}

const cqActionNames={assinar:'Assinatura eletrônica',classificar:'Etiqueta',cancelar:'Cancelamento'}
function cqManage(current,panel,f,acao) {
  const row=f.documento
  const fields=cq('Fields')
  fields.replaceChildren()
  cq('Error').textContent=''
  cq('Heading').textContent=cqActionNames[acao]
  cq('Scope').textContent=[row.unidade,cqAreas[row.area],localDate(row.inicio)+' a '+localDate(row.fim)].join(' · ')
  cqAdd(fields,'strong','Emissão '+row.id)
  cqAdd(fields,'small','SHA-256 · '+row.resumo)
  const submit=cq('Save')
  submit.hidden=submit.disabled=cq('Close').disabled=false
  submit.textContent={assinar:'Confirmar assinatura',classificar:'Salvar etiqueta',cancelar:'Cancelar emissão'}[acao]
  let detail,password,confirm
  if (acao==='classificar') {
    detail=cqField(fields,'etiqueta','Etiqueta','select')
    for (const value of ['Sem etiqueta','Rascunho','Revisão interna','Mensal'])
      detail.add(new Option(value,value,false,value===f.etiqueta))
  } else {
    if (acao==='cancelar') detail=cqField(fields,'motivo','Motivo do cancelamento','text','',500)
    cqAdd(fields,'p',acao==='assinar'?'O comprovante ficará separado do PDF original. Ensaio sem validade oficial.':
      'O cancelamento é definitivo. O PDF original e os registros anteriores continuarão disponíveis para consulta.')
    cqAdd(fields,'small','Conta responsável · '+session.email)
    password=cqField(fields,'senha','Sua senha do portal','password')
    password.autocomplete='current-password'
    const label=cqAdd(fields,'label','','cq-confirm')
    confirm=cqAdd(label,'input','')
    confirm.type='checkbox'
    confirm.required=true
    cqAdd(label,'span',acao==='assinar'?panel.declaracao:'Confirmo o cancelamento desta emissão.')
  }
  cq('Form').onsubmit=async event=>{
    event.preventDefault()
    if (current!==cqState || submit.disabled) return
    submit.disabled=cq('Close').disabled=true
    cq('Error').textContent=''
    try {
      const request=api(cqPath('gestao'),{id:row.id,revisao:f.eventos.length,resumo:row.resumo,acao,
        detalhe:detail?.value,confirmar:!!confirm?.checked,senha:password?.value})
      if (password) password.value=''
      await request
      if (current!==cqState) return
      cq('Dialog').close()
      await cqLoad(null,cqActionNames[acao]+' registrada.')
    } catch (err) {
      if (current===cqState) nativeFailure(err,cq('Error'))
    } finally {
      if (current===cqState) submit.disabled=cq('Close').disabled=false
    }
  }
  cq('Dialog').showModal()
  const first=detail || password
  first.focus()
}
cq('Dialog').addEventListener('close',()=>{
  const password=cq('Fields').querySelector('input[type=password]')
  if (password) password.value=''
})

'use strict'

// Cada rota volta a consultar as permissões do vínculo antes de abrir uma rotina.
const labsViews = {auditoria:'Auditoria',pendencias:'Pendências de CQ',qualidade:'Controle de qualidade',reagentes:'Reagentes',equipamentos:'Manutenção',interfaceamento:'Interfaceamento',inicio:'Visão geral', temperatura:'Temperatura', relatorios:'Relatórios', recepcao:'Recepção', cobas:'COBAS MIRA', modulos:'Meus acessos'}
const labButtons = document.querySelectorAll('#labsNav [data-view]')

function labsShell(active) {
  byId('workspace').classList.toggle('inside-labs',active)
  byId('chooseUnit').hidden=!active
  byId('chooseUnit').setAttribute('aria-expanded','false')
  byId('unitControls').hidden=active
  byId('labsNav').hidden=!active
  byId('portalNav').hidden=active
  document.querySelector('.company-head').hidden=active
  byId('productName').textContent=active?'Área da equipe':'Portal do cliente'
  byId('brandArea').textContent='Área da equipe'
  byId(active?'teamPermissions':'rights').append(byId('permissions').parentElement)
  byId(active?'teamPermissions':'home').append(byId('contractBox'))
  if (!active) {
    document.title='Portal do cliente · Hexxon'
    clearDashboard()
    byId('viewSubtitle').textContent=''
    byId('viewTitle').textContent=''
  }
}

function clearDashboard() {
  conversa.reset()
  resetNative()
  temperatura.reset()
  relatorios.reset()
  recepcao.reset()
  institucional.reset()
  byId('centralWork').hidden=true
  byId('centralWork').replaceChildren()
  for (const id of ['metricsLabs','workQueue','activity','dashboardStatus']) byId(id).replaceChildren()
  byId('emptyLabs').hidden=true
}

const productRoutes={auditoria:'/labs/auditoria',pendencias:'/labs/pendencias-cq',qualidade:'/labs/qualidade',reagentes:'/labs/reagentes',equipamentos:'/labs/equipamentos',interfaceamento:'/labs/equipamentos#interfaceamento',inicio:'/labs/', temperatura:'/labs/temperatura', relatorios:'/labs/relatorios', recepcao:'/labs/recepcao', cobas:'/labs/cobas', modulos:'/labs/acessos'}
function canOpenInterfaces(entry) {
  return entry.integracoes.cobas || entry.modulos.includes('integracao_cobas') || entry.modulos.includes(nativeViews.equipamentos.module)
}
function expandEquipment(open) {
  byId('equipmentNav').hidden=!open
  byId('equipmentToggle').setAttribute('aria-expanded',String(open))
}
document.getElementById('equipmentToggle').onclick=()=>expandEquipment(byId('equipmentNav').hidden)

function labRoute() {
  if (location.pathname+location.hash===productRoutes.interfaceamento) return 'interfaceamento'
  if (location.pathname==='/labs') return 'inicio'
  const route=Object.keys(productRoutes).find(key=>productRoutes[key]===location.pathname)
  if (route) return route
  const match=location.hash.match(/^#labs\/(inicio|temperatura|cobas|modulos)$/)
  return match?.[1]
}

function goLab(view,options) {
  navigate('product',view,options).catch(fail)
}

function showLabView(entry,view,summary,options) {
  const links=entry.integracoes
  const enabled={inicio:true,temperatura:entry.temperaturas,cobas:links.cobas,modulos:true}
  for (const [name,spec] of Object.entries(nativeViews)) enabled[name]=entry.modulos.includes(spec.module)
  const hasNative=Object.keys(nativeViews).some(k=>enabled[k])
  enabled.auditoria=entry.contexto.papel==='administrador'
  enabled.pendencias=enabled.auditoria && entry.modulos.includes('controle_qualidade')
  enabled.recepcao=entry.modulos.includes('recepcao_resultados')
  enabled.relatorios=hasNative || entry.temperaturas
  display('product')
  const hasCobas = links.cobas || entry.modulos.includes('integracao_cobas')
  byId('operationsLabel').hidden=!entry.temperaturas && !hasCobas && !hasNative && !enabled.recepcao
  const interfaces=view==='interfaceamento' || view==='cobas'
  const equipment=interfaces || view==='equipamentos'
  enabled.interfaceamento=canOpenInterfaces(entry)
  const toggle=byId('equipmentToggle')
  toggle.hidden=!enabled.interfaceamento
  if (equipment) toggle.setAttribute('aria-current','location')
  else toggle.removeAttribute('aria-current')
  expandEquipment(equipment)
  for (const button of labButtons) {
    button.hidden=!enabled[button.dataset.view]
    if (button.dataset.view===(interfaces?'interfaceamento':view)) button.setAttribute('aria-current','page')
    else button.removeAttribute('aria-current')
  }
  const title=interfaces?labsViews.interfaceamento:labsViews[view]
  byId('viewTitle').textContent=title
  byId('crumb').textContent=equipment?'Equipamentos / '+title:title
  document.title=title+' · Hexxon Labs'
  const c=entry.contexto
  byId('productName').textContent=c.empresa
  byId('viewSubtitle').textContent=[c.unidade || 'Todas as unidades',roles[c.papel]].join(' · ')
  byId('dashboard').hidden=byId('dashboardActions').hidden=view!=='inicio'
  byId('quickReading').hidden=!entry.temperaturas
  byId('catalog').hidden=view!=='modulos'
  byId('routines').hidden=!interfaces
  byId('equipmentEmpty').hidden=!interfaces || hasCobas
  byId('cobasRow').hidden=!interfaces || !hasCobas
  byId('labLinks').open=false
  byId('viewTitle').focus({preventScroll:true})
  window.scrollTo(0,0)
  if (view==='inicio') {
    renderDashboard(summary)
  }
  if (view==='temperatura') {
    temperatura.open(options?.pointId,options?.filter)
  }
  if (view==='relatorios') {
    relatorios.open()
  }
  if (view==='recepcao') {
    recepcao.open(options)
  }
  if (view==='auditoria' || view==='pendencias') {
    const host=byId('centralWork')
    host.hidden=false
    if (view==='auditoria') centrais.auditoria(host,'contextos/'+c.vinculoId+'/auditoria',entry.modulos)
    else centrais.pendencias(host,entry.revisarCQ,options)
  }
  if (view==='modulos') {
    institucional.open()
  }
  if (nativeViews[view]) openNative(view,options?.filter,options?.destino)
  cqExpand(view==='qualidade')
  if (interfaces && hasCobas) {
    byId('showCobas').dataset.mode = links.cobas ? 'ensaio' : 'real'
    byId('showCobas').click()
  }
  return view
}

function labAction(parent,text,view,options) {
  const button=appendText(parent,'button',text)
  button.className='hx-btn plain lab-link'
  button.onclick=()=>goLab(view,options)
  return button
}

function labPanel(parent,title) {
  const panel=appendText(byId(parent),'section','')
  panel.className='hx-panel'
  appendText(panel,'h2',title)
  return panel
}

function metric(title,total,hint) {
  const box=appendText(byId('metricsLabs'),'div','')
  appendText(box,'span',title)
  appendText(box,'strong',total)
  if (title==='Fichas retidas' && total>0) box.classList.add('retained')
  appendText(box,'small',hint)
}

function renderDashboard({temperatura:t,cobas,falhaTemperatura,entrada,rotinas}) {
  const status=byId('dashboardStatus')
  const available=Object.entries(nativeViews).filter(([,spec])=>entrada.modulos.includes(spec.module))
  const hasRecepcao=entrada.modulos.includes('recepcao_resultados')
  if (hasRecepcao) {
    const badge=byId('recepcaoBadge')
    const total=(rotinas.marcacoesPendentes||0)+(rotinas.conversasHumano||0)
    if (badge) { badge.hidden=total===0; badge.textContent=total>99?'99+':String(total) }
  }
  if (available.length || hasRecepcao) {
    if(hasRecepcao && entrada.contexto.papel==='administrador') intelligenceLabs(labPanel('workQueue','Hexxon Intelligence'))
    const quick=labPanel('activity','Rotinas · '+rotinas.unidade)
    const alertas=[]
    for (const [name] of available) {
      const line=appendText(quick,'div','')
      line.className='lab-line'
      labAction(line,labsViews[name]+' →',name)
      const counts=rotinas.indicadores.find(i=>i.rotina===name)
      const total=counts?.abertos || 0
      const late=counts?.atrasados || 0
      let summaryText
      if (name==='reagentes') {
        summaryText=total+(total===1?' lote':' lotes')+' · '+late+(late===1?' vencido':' vencidos')
        if (rotinas.lotesVencendo) summaryText+=' · '+rotinas.lotesVencendo+' vencem em 30 d'
        if (rotinas.pendenciasEstoque) summaryText+=' · '+rotinas.pendenciasEstoque+' para conferir'
        if (late) alertas.push(['Reagentes vencidos',late+(late===1?' lote vencido':' lotes vencidos'),'reagentes','late'])
        if (rotinas.lotesVencendo) alertas.push(['Validade próxima (30 d)',rotinas.lotesVencendo+(rotinas.lotesVencendo===1?' lote':' lotes'),'reagentes','soon'])
        if (rotinas.pendenciasEstoque) alertas.push(['Conciliação de estoque',rotinas.pendenciasEstoque+(rotinas.pendenciasEstoque===1?' pendência':' pendências'),'reagentes','review'])
      } else if (name==='qualidade') {
        summaryText=(rotinas.cqMes||0)+(rotinas.cqMes===1?' medição no mês':' medições no mês')+
          (total?' · '+total+(total===1?' revisão':' revisões'):'')
        if (late) alertas.push(['Revisões de CQ em atraso',late+(late===1?' documento':' documentos'),'qualidade','late'])
      } else {
        summaryText=total+(total===1?' agendada':' agendadas')+' · '+late+' em atraso'+
          (rotinas.manutencoesSemana?' · '+rotinas.manutencoesSemana+' em 7 d':'')
        if (late) alertas.push(['Manutenções em atraso',late+(late===1?' ficha':' fichas'),'equipamentos','late'])
        if (rotinas.manutencoesHoje) alertas.push(['Manutenções de hoje',rotinas.manutencoesHoje+(rotinas.manutencoesHoje===1?' ficha':' fichas'),'equipamentos','today'])
        if (rotinas.manutencoesSemana) alertas.push(['Manutenções nos próximos 7 dias',rotinas.manutencoesSemana+(rotinas.manutencoesSemana===1?' ficha':' fichas'),'equipamentos','week'])
      }
      const detail=appendText(line,'small',summaryText)
      if (late) detail.className='late'
    }
    if (hasRecepcao) {
      const line=appendText(quick,'div','')
      line.className='lab-line'
      labAction(line,'Recepção →','recepcao')
      const p=rotinas.marcacoesPendentes||0,ch=rotinas.conversasHumano||0
      const detail=appendText(line,'small',p+(p===1?' marcação pendente':' marcações pendentes')+(ch?' · '+ch+' aguardando humano':''))
      if (ch) detail.className='late'
    }
    if (rotinas.pendenciasCQ) alertas.push(['Pendências de CQ',rotinas.pendenciasCQ+' para conferir','pendencias'])
    if (rotinas.marcacoesPendentes) alertas.push(['Marcações pendentes (CompuLab)',rotinas.marcacoesPendentes+(rotinas.marcacoesPendentes===1?' ficha':' fichas'),'recepcao',{tab:'marcacoes'}])
    if (rotinas.conversasHumano) alertas.push(['Chat da recepção aguardando humano',rotinas.conversasHumano+(rotinas.conversasHumano===1?' conversa':' conversas'),'recepcao',{tab:'conversas'}])
    if (rotinas.tempNaoConformesMes) alertas.push(['Temperatura fora da faixa (mês)',rotinas.tempNaoConformesMes+(rotinas.tempNaoConformesMes===1?' desvio':' desvios'),'temperatura','NAO_CONFORME'])
    if (rotinas.calibracoesVencendo) alertas.push(['Calibrações de termômetros (30 d)',rotinas.calibracoesVencendo+(rotinas.calibracoesVencendo===1?' ponto':' pontos'),'temperatura','expiring'])
    if (available.length) {
      triagem.prioridades(labPanel('workQueue','Prioridades da unidade'),entrada.modulos)
      triagem.resumoPainel(labPanel('activity','Resumo operacional'),entrada.modulos)
    }
    if (alertas.length) {
      const box=labPanel('workQueue','Atenção operacional')
      for (const [titulo,detalhe,dest,filter] of alertas) {
        const line=appendText(box,'div','')
        line.className='lab-line'
        const info=appendText(line,'div','')
        appendText(info,'strong',titulo)
        appendText(info,'small',detalhe)
        const opts=filter && typeof filter==='object' ? filter : {filter}
        const action=labAction(line,'Abrir →',dest,opts)
        action.setAttribute('aria-label','Abrir '+titulo.toLocaleLowerCase('pt-BR'))
      }
    }
  }
  byId('emptyLabs').hidden=entrada.temperaturas || entrada.integracoes.cobas || available.length>0 || entrada.modulos.includes('recepcao_resultados')
  if (!byId('emptyLabs').hidden) {
    labAction(byId('workQueue'),'Ver rotinas autorizadas →','modulos')
    return
  }
  if (falhaTemperatura) {
    status.textContent='Temperatura indisponível. Atualize para tentar novamente.'
  } else {
    status.textContent=(t?t.data.split('-').reverse().join('/')+' · ':'')+
      'Atualizado às '+new Date().toLocaleTimeString('pt-BR',{hour:'2-digit',minute:'2-digit'})
  }
  if (t) {
    metric('Medições hoje',t.semana.at(-1).total,'Temperatura')
    metric('Pontos com registro',(t.ativos-t.semRegistro.length)+' de '+t.ativos,'Pontos ativos hoje')
    const queue=labPanel('workQueue','Pontos sem registro hoje')
    if (!t.ativos) appendText(queue,'p','Cadastre um ponto ao registrar a primeira medição.')
    else if (!t.semRegistro.length) appendText(queue,'p','Todos os pontos ativos já têm registro hoje.')
    for (const point of t.semRegistro) {
      const line=appendText(queue,'div','')
      line.className='lab-line'
      const label=appendText(line,'div','')
      appendText(label,'strong',point.nome)
      appendText(label,'small',point.codigo)
      labAction(line,'Registrar →','temperatura',{pointId:point.id})
    }
    const trend=labPanel('activity','Medições por dia')
    appendText(trend,'p','Temperatura · Últimos 7 dias')
    const chart=appendText(trend,'div','')
    chart.className='lab-chart'
    const max=Math.max(1,...t.semana.map(d=>d.total))
    for (const day of t.semana) {
      const col=appendText(chart,'div','')
      const label=day.data.slice(5).split('-').reverse().join('/')
      appendText(col,'strong',day.total)
      const track=appendText(col,'div','')
      const bar=appendText(track,'div','')
      bar.style.height=(100*day.total/max)+'%'
      appendText(col,'small',label)
    }
  }
  if (cobas) {
    metric('Fichas disponíveis',cobas.fichas,'COBAS MIRA · Ensaio')
    metric('Fichas retidas',cobas.retidas,'COBAS MIRA · Ensaio')
    const lot=labPanel(t?'activity':'workQueue','COBAS MIRA')
    const line=appendText(lot,'div','')
    line.className='lab-line'
    const desc=appendText(line,'div','')
    appendText(desc,'strong','Lote simulado')
    appendText(desc,'small',cobas.blocosRetidos+(cobas.blocosRetidos===1?' bloco fora da fila':' blocos fora da fila'))
    labAction(line,'Consultar lote →','cobas')
  }
  if (t) {
    const recent=labPanel('workQueue','Últimas medições de hoje')
    if (!t.recentes.length) appendText(recent,'p','Nenhuma medição registrada hoje.')
    for (const r of t.recentes) {
      const line=appendText(recent,'div','')
      line.className='lab-line'
      const info=appendText(line,'div','')
      appendText(info,'strong',r.ponto)
      appendText(info,'small',r.responsavel)
      appendText(line,'span',r.hora.slice(0,5))
    }
    labAction(recent,'Ver histórico mensal →','temperatura')
  }
}

for (const button of labButtons) {
  button.onclick=button.dataset.view==='qualidade'
    ? ()=>cqExpand(cq('Nav').hidden)
    : ()=>goLab(button.dataset.view)
}
document.getElementById('quickReading').onclick=()=>goLab('temperatura',{pointId:'new'})
document.getElementById('updateDashboard').onclick=()=>goLab('inicio')


document.getElementById('chooseUnit').onclick=()=>{
  const row=byId('unitControls')
  row.hidden=!row.hidden
  byId('chooseUnit').setAttribute('aria-expanded',String(!row.hidden))
  if (!row.hidden) byId('context').focus()
}

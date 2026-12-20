'use strict'

// Cada rota volta a consultar as permissões do vínculo antes de abrir uma rotina.
const labsViews = {qualidade:'Controle de qualidade',reagentes:'Reagentes',equipamentos:'Equipamentos',inicio:'Visão geral', temperatura:'Temperatura', cobas:'COBAS MIRA', modulos:'Meus acessos'}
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
  resetNative()
  for (const id of ['metricsLabs','workQueue','activity','dashboardStatus']) byId(id).replaceChildren()
  byId('emptyLabs').hidden=true
}

const productRoutes={qualidade:'/labs/qualidade',reagentes:'/labs/reagentes',equipamentos:'/labs/equipamentos',inicio:'/labs/', temperatura:'/labs/temperatura', cobas:'/labs/cobas', modulos:'/labs/acessos'}
function labRoute() {
  if (location.pathname==='/labs') return 'inicio'
  const route=Object.keys(productRoutes).find(key=>productRoutes[key]===location.pathname)
  if (route) return route
  const match=location.hash.match(/^#labs\/(inicio|temperatura|cobas|modulos)$/)
  return match?.[1]
}

function goLab(view,pointId) {
  navigate('product',view,pointId).catch(fail)
}

function showLabView(entry,view,summary,pointId) {
  const links=entry.integracoes
  const enabled={inicio:true,temperatura:entry.temperaturas,cobas:links.cobas,modulos:true}
  for (const [name,spec] of Object.entries(nativeViews)) enabled[name]=entry.modulos.includes(spec.module)
  display('product')
  const hasNative=Object.keys(nativeViews).some(k=>enabled[k])
  byId('operationsLabel').hidden=!entry.temperaturas && !links.cobas && !hasNative
  for (const button of labButtons) {
    button.hidden=!enabled[button.dataset.view]
    if (button.dataset.view===view) button.setAttribute('aria-current','page')
    else button.removeAttribute('aria-current')
  }
  byId('crumb').textContent=byId('viewTitle').textContent=labsViews[view]
  document.title=labsViews[view]+' · Hexxon Labs'
  const c=entry.contexto
  byId('productName').textContent=c.empresa
  byId('viewSubtitle').textContent=[c.unidade || 'Todas as unidades',roles[c.papel]].join(' · ')
  byId('dashboard').hidden=byId('dashboardActions').hidden=view!=='inicio'
  byId('quickReading').hidden=!entry.temperaturas
  byId('catalog').hidden=view!=='modulos'
  byId('routines').hidden=view!=='temperatura' && view!=='cobas'
  byId('tempRow').hidden=view!=='temperatura'
  byId('cobasRow').hidden=view!=='cobas'
  byId('labLinks').open=false
  byId('viewTitle').focus({preventScroll:true})
  window.scrollTo(0,0)
  if (view==='inicio') {
    renderDashboard(summary)
  }
  if (view==='temperatura') {
    if (pointId) beginReading(pointId)
    else byId('showTemperature').click()
  }
  if (nativeViews[view]) openNative(view)
  if (view==='cobas') byId('showCobas').click()
  return view
}

function labAction(parent,text,view,pointId) {
  const button=appendText(parent,'button',text)
  button.className='lab-link'
  button.onclick=()=>goLab(view,pointId)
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
  if (available.length) {
    const quick=labPanel('activity','Rotinas · '+rotinas.unidade)
    for (const [name] of available) {
      const line=appendText(quick,'div','')
      line.className='lab-line'
      labAction(line,labsViews[name]+' →',name)
      const counts=rotinas.indicadores.find(i=>i.rotina===name)
      const total=counts?.abertos || 0
      const late=counts?.atrasados || 0
      const detail=appendText(line,'small',name==='reagentes'
        ? total+(total===1?' lote':' lotes')+' · '+late+(late===1?' vencido':' vencidos')
        : total+(total===1?' pendente':' pendentes')+' · '+late+' em atraso')
      if (name==='reagentes' && rotinas.pendenciasEstoque) {
        detail.append(' · '+rotinas.pendenciasEstoque+' para conferir')
      }
      if (late) detail.className='late'
    }
  }
  byId('emptyLabs').hidden=entrada.temperaturas || entrada.integracoes.cobas || available.length>0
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
      labAction(line,'Registrar →','temperatura',point.id)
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

for (const button of labButtons) button.onclick=()=>goLab(button.dataset.view)
document.getElementById('quickReading').onclick=()=>goLab('temperatura','new')
document.getElementById('updateDashboard').onclick=()=>goLab('inicio')


document.getElementById('chooseUnit').onclick=()=>{
  const row=byId('unitControls')
  row.hidden=!row.hidden
  byId('chooseUnit').setAttribute('aria-expanded',String(!row.hidden))
  if (!row.hidden) byId('context').focus()
}

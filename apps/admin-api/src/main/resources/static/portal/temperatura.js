'use strict'

// Controle térmico nativo da Plataforma Hexxon. Sem dependência do LabBio local.
const temperatura=(()=>{
  const categorias={GELADEIRA:'Geladeira',FREEZER:'Freezer',ESTUFA:'Estufa',
    BANHO_MARIA:'Banho-Maria',AMBIENTE:'Ambiente',OUTRO:'Outro'}
  const areas={GERAL:'Geral',BIOQUIMICA:'Bioquímica',HEMATOLOGIA:'Hematologia',IMUNOLOGIA:'Imunologia',
    MICROBIOLOGIA:'Microbiologia',COAGULACAO:'Coagulação',UROANALISE:'Uroanálise',
    PARASITOLOGIA:'Parasitologia',COLETA:'Coleta',ESTOQUE:'Estoque'}
  const frequencias={DIARIO_1X:'1x ao dia',DIARIO_2X:'2x ao dia',DIARIO_3X:'3x ao dia',SEMANAL:'Semanal'}
  const periodos={UNICO:'Único',MANHA:'Manhã',TARDE:'Tarde',NOITE:'Noite'}
  const el=id=>document.getElementById(id)
  let session=null
  let tab='medicoes'

  const fmtNum=(n,suf='')=>n==null?'—':Number(n).toLocaleString('pt-BR',{minimumFractionDigits:1,maximumFractionDigits:2})+suf
  const fmtDate=d=>d?d.split('-').reverse().join('/'):'—'
  const fmtTime=t=>t?t.slice(0,5):'—'
  const apiBase=()=>labsPath()+'temperatura/'
  const unitName=()=>el('tempUnit').selectedOptions[0]?.text || ''

  function btn(parent,label,click,variant='') {
    const b=appendText(parent,'button',label)
    b.type='button'
    b.className='hx-btn'+(variant?' '+variant:'')
    b.onclick=click
    return b
  }

  function field(host,name,label,type='text',value='',required=false,extra={}) {
    const wrap=appendText(host,'label',label)
    wrap.className='hx-field'
    const tag=type==='select'?'select':type==='textarea'?'textarea':'input'
    const input=appendText(wrap,tag,'')
    input.name=name
    input.required=required
    if (type==='select') {
      if (extra.empty!==undefined) input.add(new Option(extra.empty,''))
      for (const [k,v] of Object.entries(extra.options||{})) input.add(new Option(v,k))
    } else if (type==='textarea') {
      input.rows=extra.rows||3
      input.maxLength=extra.max||500
    } else {
      input.type=type
      if (type==='number') { input.step=extra.step||'0.01'; input.min=extra.min??'-999.99'; input.max=extra.max??'999.99' }
      if (type==='text') input.maxLength=extra.max||100
      if (type==='date') { input.min='1900-01-01'; input.max=extra.max||'9999-12-31' }
    }
    if (extra.placeholder) input.placeholder=extra.placeholder
    if (type!=='file') input.value=value??''
    return input
  }

  function pair(host) {
    const div=appendText(host,'div','')
    div.className='temp-pair'
    return div
  }

  function reset() {
    session=null
    tab='medicoes'
    const dialog=el('tempDialog')
    if (dialog?.open) dialog.close()
    const work=el('tempWork')
    if (!work) return
    work.hidden=true
    for (const id of ['tempUnit','tempFilterPoint','tempStats','tempPending','tempList','tempChart','tempPointsList','tempFields','tempNotice','tempError','tempContext'])
      el(id)?.replaceChildren()
    if (el('tempFilterStatus')) el('tempFilterStatus').value=''
    el('tempMonth').value=''
    el('tempPointFilter').value='active'
    if (el('tempPointSearch')) el('tempPointSearch').value=''
    if (el('tempShowCancelled')) el('tempShowCancelled').checked=false
    el('tempPending').hidden=true
    el('tempChart').hidden=true
  }

  function currentMonth(today) { return today.slice(0,7) }

  async function open(pointId,filter) {
    const work=el('tempWork')
    work.hidden=false
    if (filter==='NAO_CONFORME') el('tempFilterStatus').value=filter
    if (filter==='expiring') el('tempPointFilter').value=filter
    setTab(filter==='expiring'?'pontos':'medicoes')
    await load(null,'',pointId)
  }

  function setTab(next) {
    tab=next
    for (const b of document.querySelectorAll('#tempTabs button'))
      b.setAttribute('aria-pressed',String(b.dataset.tempTab===next))
    el('tempReadingsPanel').hidden=next!=='medicoes'
    el('tempPointsPanel').hidden=next!=='pontos'
  }

  async function load(unit,notice='',openPointId=null) {
    const state={unit:unit||el('tempUnit').value||null,pontos:[],medicoes:[],resumo:null,task:null}
    session=state
    el('tempNotice').textContent='Carregando…'
    el('tempNewReading').disabled=el('tempNewPoint').disabled=true
    try {
      const data=await api(apiBase()+'pontos'+(state.unit?'?unidade='+state.unit:''))
      if (state!==session) return
      Object.assign(state,data)
      const selUnit=el('tempUnit')
      selUnit.replaceChildren(...data.unidades.map(u=>new Option(u.nome,u.id)))
      selUnit.value=data.unidade
      selUnit.parentElement.hidden=data.unidades.length===1
      if (!el('tempMonth').value) el('tempMonth').value=currentMonth(data.hoje)
      el('tempNewPoint').disabled=false
      el('tempNewReading').disabled=!data.pontos.some(p=>p.ativo)
      syncPointFilter(state)
      renderStats(state)
      renderPending(state)
      renderPoints(state)
      await loadReadings(state)
      if (state!==session) return
      el('tempNotice').textContent=notice
      if (openPointId) {
        if (openPointId==='new') {
          const active=state.pontos.filter(p=>p.ativo)
          if (!active.length) openDrawer(state,'criarPonto')
          else openDrawer(state,'registrar',null,active.length===1?active[0].id:null)
        } else if (state.pontos.some(p=>p.id===openPointId && p.ativo)) {
          openDrawer(state,'registrar',null,openPointId)
        }
      }
    } catch (err) {
      if (state===session) nativeFailure(err,el('tempNotice'))
    }
  }

  function syncPointFilter(state) {
    const select=el('tempFilterPoint')
    const prev=select.value
    select.replaceChildren(new Option('Todos os pontos',''))
    for (const p of state.pontos)
      select.add(new Option(p.nome+' ('+p.codigo+')'+(p.ativo?'':' · Inativo'),p.id))
    if (state.pontos.some(p=>p.id===prev)) select.value=prev
  }

  function readingParams(state) {
    const params=new URLSearchParams({unidade:state.unidade})
    const ponto=el('tempFilterPoint').value
    if (ponto) params.set('ponto',ponto)
    const ym=el('tempMonth').value || currentMonth(state.hoje)
    const [ano,mes]=ym.split('-')
    if (ano && mes) { params.set('ano',ano); params.set('mes',String(Number(mes))) }
    const sit=el('tempFilterStatus').value
    if (sit) params.set('situacao',sit)
    if (el('tempShowCancelled').checked) params.set('incluirAnuladas','true')
    return params
  }

  async function loadReadings(state) {
    if (state!==session) return
    const list=el('tempList')
    list.textContent='Consultando medições…'
    try {
      const rows=await api(apiBase()+'medicoes?'+readingParams(state))
      if (state!==session) return
      state.medicoes=rows
      renderChart(state)
      renderReadings(state)
    } catch (err) {
      if (state===session) nativeFailure(err,list)
    }
  }

  function renderStats(state) {
    const r=state.resumo
    const host=el('tempStats')
    host.replaceChildren()
    const items=[
      ['Medições hoje',r.registrosHoje,false,()=>{setTab('medicoes');el('tempFilterStatus').value='';loadReadings(state)}],
      ['Pendentes hoje',r.pendentesHoje.length,r.pendentesHoje.length>0,()=>{setTab('medicoes');el('tempPending').scrollIntoView({block:'nearest'})}],
      ['Não conformes (mês)',r.naoConformesMes,r.naoConformesMes>0,()=>{setTab('medicoes');el('tempFilterStatus').value='NAO_CONFORME';loadReadings(state)}],
      ['Calibrações (30 d)',r.calibracoesVencendo,r.calibracoesVencendo>0,()=>{setTab('pontos');el('tempPointFilter').value='expiring';renderPoints(state)}]
    ]
    for (const [label,val,alert,action] of items) {
      const b=btn(host,'',action)
      if (alert) b.dataset.alert='true'
      appendText(b,'span',label)
      appendText(b,'strong',val)
    }
  }

  function renderPending(state) {
    const box=el('tempPending')
    const pendentes=state.resumo.pendentesHoje
    box.replaceChildren()
    if (!state.pontos.some(p=>p.ativo)) {
      box.hidden=false
      const row=appendText(box,'div','')
      row.className='hx-row'
      const info=appendText(row,'div','')
      appendText(info,'strong','Nenhum ponto de monitoramento cadastrado nesta unidade')
      appendText(info,'small','Cadastre geladeiras, freezers, estufas ou ambientes para iniciar o controle diário.')
      btn(row,'+ Novo ponto',()=>openDrawer(state,'criarPonto'),'primary')
      return
    }
    if (!pendentes.length) { box.hidden=true; return }
    box.hidden=false
    const head=appendText(box,'div','')
    head.className='hx-row'
    appendText(head,'strong','Pendentes hoje ('+pendentes.length+')')
    appendText(head,'small','Pontos ativos ainda sem leitura em '+fmtDate(state.hoje))
    const grid=appendText(box,'div','')
    grid.className='temp-pending-grid'
    for (const p of pendentes) {
      const card=appendText(grid,'div','')
      card.className='temp-pending-card'
      const info=appendText(card,'div','')
      appendText(info,'strong',p.nome)
      appendText(info,'small',p.codigo)
      btn(card,'Registrar',()=>openDrawer(state,'registrar',null,p.id),'plain')
    }
  }

  function renderChart(state) {
    const host=el('tempChart')
    host.replaceChildren()
    const pointId=el('tempFilterPoint').value
    const point=state.pontos.find(p=>p.id===pointId)
    const rows=state.medicoes.filter(m=>!m.anulada).slice().reverse()
    if (!point || rows.length<2) { host.hidden=true; return }
    host.hidden=false
    const vals=[point.minTemp,point.maxTemp,...rows.flatMap(r=>[r.tempMin,r.tempMax])].map(Number)
    const low=Math.min(...vals)-1, high=Math.max(...vals)+1, span=Math.max(1,high-low)
    const W=620,H=190,L=44,R=16,T=16,B=28
    const x=i=>L+(W-L-R)*(i/(rows.length-1))
    const y=v=>T+(H-T-B)*(1-(v-low)/span)
    const ns='http://www.w3.org/2000/svg'
    const mk=(tag,attrs)=>{
      const n=document.createElementNS(ns,tag)
      for (const [k,v] of Object.entries(attrs)) n.setAttribute(k,String(v))
      return n
    }
    const svg=mk('svg',{viewBox:`0 0 ${W} ${H}`,role:'img','aria-label':'Gráfico de mínima e máxima de '+point.nome})
    // Faixa aceitável sombreada
    svg.append(mk('rect',{x:L,y:y(point.maxTemp),width:W-L-R,height:Math.max(2,y(point.minTemp)-y(point.maxTemp)),
      fill:'var(--hx-soft)',opacity:'0.85'}))
    for (const bound of [point.maxTemp,point.minTemp]) {
      const py=y(bound)
      svg.append(mk('line',{x1:L,x2:W-R,y1:py,y2:py,stroke:'var(--hx-accent)','stroke-dasharray':'4 4','stroke-width':1}))
      const t=mk('text',{x:L-6,y:py+4,'text-anchor':'end',fill:'var(--hx-muted)'})
      t.textContent=fmtNum(bound,'°')
      svg.append(t)
    }
    const maxPts=rows.map((r,i)=>`${x(i)},${y(r.tempMax)}`).join(' ')
    const minPts=rows.map((r,i)=>`${x(i)},${y(r.tempMin)}`).join(' ')
    svg.append(mk('polyline',{points:maxPts,fill:'none',stroke:'var(--hx-accent)','stroke-width':2}))
    svg.append(mk('polyline',{points:minPts,fill:'none',stroke:'var(--hx-muted)','stroke-width':1.8}))
    rows.forEach((r,i)=>{
      const bad=r.situacao==='NAO_CONFORME'
      for (const v of [r.tempMax,r.tempMin]) {
        const dot=mk('circle',{cx:x(i),cy:y(v),r:3.5,fill:bad?'var(--hx-danger)':'var(--hx-accent)'})
        const title=mk('title',{})
        title.textContent=`${fmtDate(r.data)} ${fmtTime(r.hora)} · Mín ${fmtNum(r.tempMin,' °C')} · Máx ${fmtNum(r.tempMax,' °C')}`
        dot.append(title)
        svg.append(dot)
      }
      if (i===0 || i===rows.length-1 || i%Math.max(1,Math.ceil(rows.length/6))===0) {
        const lbl=mk('text',{x:x(i),y:H-8,'text-anchor':'middle',fill:'var(--hx-muted)'})
        lbl.textContent=fmtDate(r.data).slice(0,5)
        svg.append(lbl)
      }
    })
    appendText(host,'strong',point.nome+' · Faixa aceitável '+fmtNum(point.minTemp,' °C')+' a '+fmtNum(point.maxTemp,' °C'))
    host.append(svg)
  }

  function renderReadings(state) {
    const rows=state.medicoes
    const list=el('tempList')
    list.replaceChildren()
    el('tempCount').textContent=rows.length+(rows.length===1?' medição':' medições')
    el('tempCsv').disabled=el('tempPdf').disabled=!rows.some(r=>!r.anulada)
    if (!rows.length) {
      appendText(list,'p','Nenhuma medição registrada neste filtro.')
      return
    }
    for (const r of rows) {
      const art=appendText(list,'article','')
      art.className='temp-row'
      const info=appendText(art,'div','')
      btn(info,r.pontoNome,()=>openDrawer(state,'detalhes',r),'plain lab-link')
      appendText(info,'small',[r.pontoCodigo,fmtDate(r.data)+' · '+fmtTime(r.hora),periodos[r.periodo]||r.periodo,r.autor].join(' · '))
      if (r.acaoCorretiva) appendText(info,'small','Ação corretiva: '+r.acaoCorretiva)
      if (r.anulada) appendText(info,'small','Anulada · '+r.motivoAnulacao)

      const vals=appendText(art,'div','')
      vals.className='temp-values'
      appendText(vals,'strong',fmtNum(r.tempMin,' °C')+' a '+fmtNum(r.tempMax,' °C'))
      const extras=[]
      if (r.tempAtual!=null) extras.push('Atual '+fmtNum(r.tempAtual,' °C'))
      if (r.umidade!=null) extras.push('UR '+fmtNum(r.umidade,'%'))
      const nFotos=(r.temFotoMax?1:0)+(r.temFotoMin?1:0)
      if (nFotos) extras.push(nFotos+(nFotos===1?' foto':' fotos'))
      if (extras.length) appendText(vals,'small',extras.join(' · '))

      const status=appendText(art,'div','')
      const tag=appendText(status,'span',r.anulada?'Anulada':r.situacao==='NAO_CONFORME'?'Não conforme':'Conforme')
      tag.className='hx-tag'
      tag.dataset.state=r.anulada?'default':r.situacao==='NAO_CONFORME'?'error':'success'
      appendText(status,'small','Rev. '+r.revisao)

      const actions=appendText(art,'div','')
      actions.className='hx-group'
      btn(actions,'Detalhes',()=>openDrawer(state,'detalhes',r),'plain')
      if (!r.anulada) btn(actions,'Editar',()=>openDrawer(state,'editar',r),'plain')
      btn(actions,'Histórico',()=>openDrawer(state,'historico',r),'plain')
    }
  }

  function calibStatus(p,hoje) {
    if (!p.validadeCalibracao) return ['Sem validade','default']
    const days=Math.round((Date.parse(p.validadeCalibracao)-Date.parse(hoje))/86400000)
    if (days<0) return ['Calibração vencida','error']
    if (days<=30) return ['Vence em '+days+(days===1?' dia':' dias'),'warning']
    return ['Calibração válida','success']
  }

  function renderPoints(state) {
    const list=el('tempPointsList')
    list.replaceChildren()
    const filter=el('tempPointFilter').value
    const query=normalized(el('tempPointSearch').value.trim())
    const rows=state.pontos.filter(p=>{
      if (filter==='active' && !p.ativo) return false
      if (filter==='inactive' && p.ativo) return false
      if (filter==='expiring') {
        if (!p.ativo || !p.validadeCalibracao) return false
        const days=(Date.parse(p.validadeCalibracao)-Date.parse(state.hoje))/86400000
        if (days>30) return false
      }
      return normalized([p.nome,p.codigo,p.termometro,p.certificado,categorias[p.categoria],areas[p.area]].join(' ')).includes(query)
    })
    if (!rows.length) {
      appendText(list,'p',state.pontos.length?'Nenhum ponto corresponde aos filtros.':'Nenhum ponto cadastrado nesta unidade.')
      return
    }
    for (const p of rows) {
      const art=appendText(list,'article','')
      art.className='temp-point-row'
      const info=appendText(art,'div','')
      appendText(info,'strong',p.nome)
      appendText(info,'small',[p.codigo,categorias[p.categoria]||p.categoria,areas[p.area]||p.area,frequencias[p.frequencia]||p.frequencia].join(' · '))
      if (p.termometro || p.certificado)
        appendText(info,'small',[p.termometro,p.certificado?'Cert. '+p.certificado:''].filter(Boolean).join(' · '))

      const limits=appendText(art,'div','')
      appendText(limits,'strong',fmtNum(p.minTemp,' °C')+' a '+fmtNum(p.maxTemp,' °C'))
      if (p.minUmidade!=null) appendText(limits,'small','Umidade '+fmtNum(p.minUmidade,'%')+' a '+fmtNum(p.maxUmidade,'%'))

      const status=appendText(art,'div','')
      if (!p.ativo) {
        const tag=appendText(status,'span','Inativo')
        tag.className='hx-tag'
      } else {
        const [txt,st]=calibStatus(p,state.hoje)
        const tag=appendText(status,'span',txt)
        tag.className='hx-tag'
        tag.dataset.state=st
        if (p.validadeCalibracao) appendText(status,'small','Até '+fmtDate(p.validadeCalibracao))
      }

      const actions=appendText(art,'div','')
      actions.className='hx-group'
      if (p.ativo) btn(actions,'Registrar',()=>openDrawer(state,'registrar',null,p.id),'plain')
      btn(actions,'Editar',()=>openDrawer(state,'editarPonto',p),'plain')
      btn(actions,p.ativo?'Inativar':'Reativar',()=>togglePoint(state,p),'plain')
    }
  }

  async function togglePoint(state,point) {
    el('tempNotice').textContent='Atualizando ponto…'
    try {
      await api(apiBase()+'pontos',{acao:point.ativo?'inativar':'reativar',unidade:state.unidade,
        id:point.id,revisao:point.revisao})
      if (state!==session) return
      await load(state.unidade,point.ativo?'Ponto inativado. Histórico preservado.':'Ponto reativado.')
    } catch (err) {
      if (state===session) nativeFailure(err,el('tempNotice'))
    }
  }

  function readPhotoInput(fileInput) {
    const file=fileInput?.files?.[0]
    if (!file) return Promise.resolve(null)
    if (!['image/jpeg','image/png','image/webp'].includes(file.type))
      return Promise.reject(new Error('Use fotos nos formatos JPEG, PNG ou WebP.'))
    if (file.size>3*1024*1024) return Promise.reject(new Error('Cada foto deve ter no máximo 3 MB.'))
    return new Promise((resolve,reject)=>{
      const reader=new FileReader()
      reader.onload=()=>resolve({nome:file.name.slice(0,160),tipo:file.type,base64:String(reader.result)})
      reader.onerror=()=>reject(new Error('Não foi possível ler a imagem selecionada.'))
      reader.readAsDataURL(file)
    })
  }

  function openDrawer(state,mode,item=null,defaultPointId=null) {
    if (state!==session) return
    const dialog=el('tempDialog')
    const fields=el('tempFields')
    fields.replaceChildren()
    el('tempError').textContent=''
    const submit=el('tempCommit')
    submit.disabled=false
    submit.classList.toggle('danger',mode==='anular')
    submit.classList.toggle('primary',mode!=='anular')
    const titles={
      registrar:'Registrar medição',editar:'Editar medição',detalhes:'Detalhes da medição',
      historico:'Histórico da medição',anular:'Anular medição',
      criarPonto:'Novo ponto de monitoramento',editarPonto:'Editar ponto'
    }
    el('tempHeading').textContent=titles[mode]
    el('tempContext').textContent=[unitName(),item?.pontoNome||item?.nome,item?.pontoCodigo||item?.codigo].filter(Boolean).join(' · ')
    submit.hidden=['detalhes','historico'].includes(mode)
    submit.textContent=mode==='anular'?'Confirmar anulação':'Salvar'
    const task={mode,envio:crypto.randomUUID(),item}
    state.task=task

    if (mode==='criarPonto' || mode==='editarPonto') {
      buildPointForm(fields,item)
    } else if (mode==='registrar' || mode==='editar') {
      buildReadingForm(state,fields,item,defaultPointId)
    } else if (mode==='detalhes') {
      buildDetails(state,fields,item)
    } else if (mode==='anular') {
      appendText(fields,'p','A medição sairá dos indicadores e das exportações, mantendo o histórico de auditoria.')
      field(fields,'motivo','Motivo obrigatório da anulação','text','',true,{max:240})
    } else if (mode==='historico') {
      loadHistory(state,fields,item,task)
    }
    if (!dialog.open) dialog.showModal()
    dialog.scrollTop=0
    fields.querySelector('input,select,textarea,button')?.focus({preventScroll:true})
  }

  function buildPointForm(fields,p) {
    field(fields,'nome','Nome do equipamento ou local','text',p?.nome||'',true,{max:100,placeholder:'Ex. Geladeira 1 · Bioquímica'})
    const p1=pair(fields)
    field(p1,'codigo','Código único','text',p?.codigo||'',true,{max:50,placeholder:'Ex. GEL-01'})
    field(p1,'categoria','Categoria','select',p?.categoria||'GELADEIRA',true,{options:categorias})
    const p2=pair(fields)
    field(p2,'area','Área / setor','select',p?.area||'GERAL',true,{options:areas})
    field(p2,'frequencia','Frequência','select',p?.frequencia||'DIARIO_1X',true,{options:frequencias})
    const p3=pair(fields)
    field(p3,'minTemp','Temperatura mínima (°C)','number',p?.minTemp??'',true)
    field(p3,'maxTemp','Temperatura máxima (°C)','number',p?.maxTemp??'',true)
    const p4=pair(fields)
    field(p4,'minUmidade','Umidade mínima % (opcional)','number',p?.minUmidade??'',false,{min:'0',max:'100'})
    field(p4,'maxUmidade','Umidade máxima % (opcional)','number',p?.maxUmidade??'',false,{min:'0',max:'100'})
    const p5=pair(fields)
    field(p5,'termometro','Termômetro / sensor','text',p?.termometro||'',false,{max:100})
    field(p5,'certificado','Certificado de calibração','text',p?.certificado||'',false,{max:100})
    field(fields,'validadeCalibracao','Validade da calibração (opcional)','date',p?.validadeCalibracao||'',false)
    field(fields,'observacoes','Observações (opcional)','textarea',p?.observacoes||'',false,{rows:2,max:500})
  }

  function buildReadingForm(state,fields,r,defaultPointId) {
    const activePoints=state.pontos.filter(p=>p.ativo || p.id===r?.pontoId)
    const pointOptions=Object.fromEntries(activePoints.map(p=>[p.id,p.nome+' ('+p.codigo+')']))
    const pointSelect=field(fields,'pontoId','Ponto de monitoramento','select',
      r?.pontoId || defaultPointId || activePoints[0]?.id || '',true,{options:pointOptions})
    const rangeHint=appendText(fields,'small','')
    const d1=pair(fields)
    const now=new Date()
    const hhmm=String(now.getHours()).padStart(2,'0')+':'+String(now.getMinutes()).padStart(2,'0')
    field(d1,'data','Data','date',r?.data||state.hoje,true,{max:state.hoje})
    field(d1,'hora','Hora','time',r?.hora?fmtTime(r.hora):hhmm,true)
    field(fields,'periodo','Período','select',r?.periodo||'UNICO',true,{options:periodos})

    const openPhoto=btn(fields,'Ler fotos do visor',()=>{
      photos.open=true
      photos.querySelector('[name=fotoMax]').focus()
    },'plain')
    openPhoto.classList.add('ia-atalho')
    conversa.ditado(fields,state.unidade,pointSelect)
    const t1=pair(fields)
    const minIn=field(t1,'tempMin','Mínima OUT (°C)','number',r?.tempMin??'',true)
    const maxIn=field(t1,'tempMax','Máxima OUT (°C)','number',r?.tempMax??'',true)

    const statusBox=appendText(fields,'div','')
    statusBox.className='hx-notice'
    statusBox.hidden=true

    const actionField=field(fields,'acaoCorretiva','Ação corretiva','textarea',r?.acaoCorretiva||'',false,
      {rows:2,max:500,placeholder:'Descreva a providência adotada em caso de desvio'})

    // Sensor interno (IN) e umidade sob demanda
    const extra=appendText(fields,'details','')
    extra.className='hx-review'
    extra.open=Boolean(r && (r.tempAtual!=null || r.tempMinIn!=null || r.tempMaxIn!=null || r.umidade!=null))
    appendText(extra,'summary','Sensor interno (IN) e umidade (opcional)')
    const e1=pair(extra)
    field(e1,'tempAtual','Temperatura atual (°C)','number',r?.tempAtual??'',false)
    const humIn=field(e1,'umidade','Umidade relativa (%)','number',r?.umidade??'',false,{min:'0',max:'100'})
    const e2=pair(extra)
    field(e2,'tempMinIn','Mínima IN (°C)','number',r?.tempMinIn??'',false)
    field(e2,'tempMaxIn','Máxima IN (°C)','number',r?.tempMaxIn??'',false)

    // Fotos do visor sob demanda (máxima e mínima)
    const photos=appendText(fields,'details','')
    photos.className='hx-review'
    photos.open=Boolean(r && (r.temFotoMax || r.temFotoMin))
    appendText(photos,'summary','Fotos do visor (opcional · até 2 imagens)')
    appendText(photos,'small','Anexe fotos em JPEG, PNG ou WebP (máx. 3 MB cada).')
    const pGrid=pair(photos)
    const photoPreview=appendText(photos,'div','')
    photoPreview.className='temp-photos'
    for (const [key,title,existing] of [['fotoMax','Foto Máxima / Geral',r?.temFotoMax],['fotoMin','Foto Mínima',r?.temFotoMin]]) {
      const inp=field(pGrid,key,title,'file','',false)
      inp.accept='image/jpeg,image/png,image/webp'
      const previewSlot=appendText(photoPreview,'div','')
      previewSlot.hidden=true
      inp.onchange=()=>{
        previewSlot.replaceChildren()
        const file=inp.files?.[0]
        if (!file || file.size>3*1024*1024 || !['image/jpeg','image/png','image/webp'].includes(file.type)) {
          previewSlot.hidden=true
          return
        }
        const remove=photos.querySelector('[name='+ (key==='fotoMax'?'removerFotoMax':'removerFotoMin') +']')
        if (remove) remove.checked=false
        previewSlot.hidden=false
        previewSlot.className='temp-photo-card'
        appendText(previewSlot,'small',title+' · '+file.name)
        const reader=new FileReader()
        reader.onload=()=>{
          if (inp.files[0]!==file) return
          const img=document.createElement('img')
          img.alt=title
          img.src=String(reader.result)
          previewSlot.append(img)
        }
        reader.readAsDataURL(file)
      }
      if (existing) {
        const rmLabel=appendText(photos,'label','')
        rmLabel.className='hx-confirm'
        const cb=document.createElement('input')
        cb.type='checkbox'
        cb.name=key==='fotoMax'?'removerFotoMax':'removerFotoMin'
        rmLabel.append(cb,'Remover '+title.toLowerCase()+' atual')
      }
    }

    field(fields,'observacoes','Observações (opcional)','textarea',r?.observacoes||'',false,{rows:2,max:500})
    if (r) field(fields,'motivo','Motivo da alteração (obrigatório)','text','',true,{max:240})

    function evaluateLive() {
      const pt=state.pontos.find(p=>p.id===pointSelect.value)
      if (!pt) return
      rangeHint.textContent='Faixa aceitável: '+fmtNum(pt.minTemp,' °C')+' a '+fmtNum(pt.maxTemp,' °C')+
        (pt.minUmidade!=null?' · Umidade '+fmtNum(pt.minUmidade,'%')+' a '+fmtNum(pt.maxUmidade,'%'):'')
      if (minIn.value==='' || maxIn.value==='') {
        statusBox.hidden=true
        actionField.required=false
        return
      }
      const lo=Number(minIn.value), hi=Number(maxIn.value)
      if (lo>hi) {
        statusBox.hidden=false
        statusBox.dataset.state='error'
        statusBox.textContent='A mínima não pode ser maior que a máxima.'
        actionField.required=false
        return
      }
      let ok=lo>=Number(pt.minTemp) && hi<=Number(pt.maxTemp)
      if (ok && humIn.value!=='') {
        const h=Number(humIn.value)
        if (pt.minUmidade!=null && h<Number(pt.minUmidade)) ok=false
        if (pt.maxUmidade!=null && h>Number(pt.maxUmidade)) ok=false
      }
      statusBox.hidden=false
      statusBox.dataset.state=ok?'success':'error'
      statusBox.textContent=ok?'Dentro da faixa aceitável (Conforme).':'Fora da faixa aceitável (Não conforme) · Informe a ação corretiva.'
      actionField.required=!ok
    }
    assistencia.visor(photos,fields,state,pointSelect,extra,evaluateLive)
    pointSelect.onchange=minIn.oninput=maxIn.oninput=humIn.oninput=evaluateLive
    evaluateLive()
  }

  function buildDetails(state,fields,r) {
    const notice=appendText(fields,'div',r.anulada?'Medição anulada · '+r.motivoAnulacao
      :r.situacao==='NAO_CONFORME'?'Não conforme'+(r.acaoCorretiva?' · Ação corretiva: '+r.acaoCorretiva:'')
      :'Conforme dentro da faixa configurada')
    notice.className='hx-notice'
    notice.dataset.state=r.anulada?'warning':r.situacao==='NAO_CONFORME'?'error':'success'

    const dl=appendText(fields,'dl','')
    for (const [k,v] of [
      ['Ponto',r.pontoNome+' ('+r.pontoCodigo+')'],['Data e hora',fmtDate(r.data)+' · '+fmtTime(r.hora)],
      ['Período',periodos[r.periodo]||r.periodo],['Faixa medida (OUT)',fmtNum(r.tempMin,' °C')+' a '+fmtNum(r.tempMax,' °C')],
      ['Temperatura atual',fmtNum(r.tempAtual,' °C')],
      ['Sensor interno (IN)',r.tempMinIn!=null||r.tempMaxIn!=null?fmtNum(r.tempMinIn,' °C')+' a '+fmtNum(r.tempMaxIn,' °C'):'—'],
      ['Umidade',fmtNum(r.umidade,'%')],['Ação corretiva',r.acaoCorretiva||'—'],
      ['Observações',r.observacoes||'—'],['Responsável',r.autor],['Revisão',String(r.revisao)]
    ]) {
      const div=appendText(dl,'div','')
      appendText(div,'dt',k)
      appendText(div,'dd',v)
    }

    if (r.temFotoMax || r.temFotoMin) {
      const photos=appendText(fields,'div','')
      photos.className='temp-photos'
      for (const [lado,has,nome,label] of [['max',r.temFotoMax,r.fotoMaxNome,'Foto Máxima / Geral'],['min',r.temFotoMin,r.fotoMinNome,'Foto Mínima']]) {
        if (!has) continue
        const card=appendText(photos,'div','')
        card.className='temp-photo-card'
        appendText(card,'small',label+(nome?' · '+nome:''))
        const img=document.createElement('img')
        img.alt=label
        img.loading='lazy'
        img.src='/portal/api/'+apiBase()+'medicoes/'+r.id+'/foto/'+lado+'?unidade='+state.unidade
        card.append(img)
      }
    }

    const actions=appendText(fields,'div','')
    actions.className='hx-group'
    actions.style.marginTop='16px'
    if (!r.anulada) btn(actions,'Editar medição',()=>openDrawer(state,'editar',r))
    btn(actions,'Histórico',()=>openDrawer(state,'historico',r))
    if (!r.anulada && state.podeAnular) btn(actions,'Anular medição',()=>openDrawer(state,'anular',r),'danger')
  }

  async function loadHistory(state,fields,r,task) {
    fields.textContent='Consultando histórico…'
    try {
      const eventos=await api(apiBase()+'medicoes/'+r.id+'/historico?unidade='+state.unidade)
      if (state!==session || task!==state.task || !el('tempDialog').open) return
      fields.replaceChildren()
      const nomes={registrar:'Medição registrada',editar:'Medição editada',anular:'Medição anulada'}
      for (const e of eventos) {
        const art=appendText(fields,'article','')
        appendText(art,'strong',nomes[e.acao]||e.acao)
        appendText(art,'small','Revisão '+e.revisao+' · '+e.autor+' · '+new Date(e.instante).toLocaleString('pt-BR'))
        appendText(art,'small',fmtDate(e.data)+' '+fmtTime(e.hora)+' · Mín '+fmtNum(e.tempMin,' °C')+' · Máx '+fmtNum(e.tempMax,' °C')+' · '+(e.situacao==='NAO_CONFORME'?'Não conforme':'Conforme'))
        if (e.assistida) appendText(art,'small','Leitura assistida · conferida pelo operador')
        if (e.acaoCorretiva) appendText(art,'small','Ação corretiva: '+e.acaoCorretiva)
        if (e.motivo) appendText(art,'p','Motivo: '+e.motivo)
      }
    } catch (err) {
      if (state===session && task===state.task) nativeFailure(err,fields)
    }
  }

  async function download(formato) {
    const state=session
    if (!state) return
    const button=el(formato==='pdf'?'tempPdf':'tempCsv')
    button.disabled=true
    try {
      const blob=await api(apiBase()+'exportar/'+formato+'?'+readingParams(state),undefined,true)
      if (state!==session) return
      const link=document.createElement('a')
      link.href=URL.createObjectURL(blob)
      link.download='temperaturas.'+formato
      link.click()
      setTimeout(()=>URL.revokeObjectURL(link.href),30000)
    } catch (err) {
      if (state===session) nativeFailure(err,el('tempNotice'))
    } finally { button.disabled=false }
  }

  const numOrNull=v=>v===''||v==null?null:Number(v)

  function bind() {
    for (const b of document.querySelectorAll('#tempTabs button'))
      b.onclick=()=>{ setTab(b.dataset.tempTab); if (b.dataset.tempTab==='pontos' && session) renderPoints(session) }
    el('tempUnit').onchange=el('tempReload').onclick=()=>{ if (session) load(el('tempUnit').value) }
    el('tempNewPoint').onclick=()=>{ if (session) openDrawer(session,'criarPonto') }
    el('tempNewReading').onclick=()=>{ if (session) openDrawer(session,'registrar') }
    el('tempFilterPoint').onchange=el('tempMonth').onchange=el('tempFilterStatus').onchange=
      el('tempShowCancelled').onchange=()=>{ if (session) loadReadings(session) }
    el('tempPointFilter').onchange=el('tempPointSearch').oninput=()=>{ if (session) renderPoints(session) }
    el('tempCsv').onclick=()=>download('csv')
    el('tempPdf').onclick=()=>download('pdf')
    const dialog=el('tempDialog')
    el('tempClose').onclick=el('tempCancel').onclick=()=>dialog.close()
    dialog.oncancel=e=>{ if (el('tempClose').disabled) e.preventDefault() }

    el('tempForm').onsubmit=async e=>{
      e.preventDefault()
      const state=session
      const submit=el('tempCommit')
      if (!state?.task || submit.disabled || submit.hidden) return
      const {mode,envio,item}=state.task
      const fd=new FormData(e.currentTarget)
      const val=k=>String(fd.get(k)??'').trim()
      el('tempError').textContent=''
      submit.disabled=true
      submit.setAttribute('aria-busy','true')
      el('tempClose').disabled=el('tempCancel').disabled=true
      try {
        if (mode==='criarPonto' || mode==='editarPonto') {
          await api(apiBase()+'pontos',{
            acao:mode==='criarPonto'?'criar':'editar',envio,unidade:state.unidade,
            id:item?.id||null,revisao:item?.revisao??null,
            nome:val('nome'),codigo:val('codigo').toUpperCase(),categoria:val('categoria'),
            area:val('area'),frequencia:val('frequencia'),
            minTemp:numOrNull(val('minTemp')),maxTemp:numOrNull(val('maxTemp')),
            minUmidade:numOrNull(val('minUmidade')),maxUmidade:numOrNull(val('maxUmidade')),
            termometro:val('termometro'),certificado:val('certificado'),
            validadeCalibracao:val('validadeCalibracao')||null,observacoes:val('observacoes')
          })
          if (state!==session) return
          dialog.close()
          await load(state.unidade,mode==='criarPonto'?'Ponto cadastrado.':'Ponto atualizado.')
        } else if (mode==='anular') {
          await api(apiBase()+'medicoes',{
            acao:'anular',unidade:state.unidade,id:item.id,revisao:item.revisao,motivo:val('motivo')
          })
          if (state!==session) return
          dialog.close()
          await load(state.unidade,'Medição anulada. Histórico preservado.')
        } else {
          const {max:leituraMax,min:leituraMin}=state.task.leituras
          const [fotoMax,fotoMin]=await Promise.all([
            readPhotoInput(e.currentTarget.querySelector('input[name=fotoMax]')),
            readPhotoInput(e.currentTarget.querySelector('input[name=fotoMin]'))
          ])
          if (state!==session || state.task?.envio!==envio) return
          await api(apiBase()+'medicoes',{
            acao:mode,envio:mode==='registrar'?envio:null,unidade:state.unidade,
            id:item?.id||null,revisao:item?.revisao??null,pontoId:val('pontoId'),
            data:val('data'),hora:val('hora'),periodo:val('periodo'),
            tempMin:numOrNull(val('tempMin')),tempMax:numOrNull(val('tempMax')),
            tempAtual:numOrNull(val('tempAtual')),tempMinIn:numOrNull(val('tempMinIn')),
            tempMaxIn:numOrNull(val('tempMaxIn')),umidade:numOrNull(val('umidade')),
            acaoCorretiva:val('acaoCorretiva'),observacoes:val('observacoes'),
            fotoMax,fotoMin,leituraMax,leituraMin,
            removerFotoMax:fd.get('removerFotoMax')==='on',
            removerFotoMin:fd.get('removerFotoMin')==='on',
            motivo:mode==='editar'?val('motivo'):null
          })
          if (state!==session) return
          dialog.close()
          await load(state.unidade,mode==='registrar'?'Medição registrada.':'Medição atualizada.')
        }
      } catch (err) {
        if (state!==session) return
        submit.disabled=false
        nativeFailure(err,el('tempError'))
      } finally {
        submit.removeAttribute('aria-busy')
        el('tempClose').disabled=el('tempCancel').disabled=false
      }
    }
  }

  document.addEventListener('DOMContentLoaded',bind)
  return {open,reset}
})()

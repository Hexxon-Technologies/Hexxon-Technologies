'use strict'

const office=(()=>{
  const nav=[...document.querySelectorAll('[data-office]')]
  const body=byId('officeBody')
  const subtitles={
    overview:'Carteira de clientes e próximos passos da equipe.',
    products:'Disponibilidade do catálogo e configuração dos contratos Labs.',
    commercial:'Valores contratados em reais. O painel não registra pagamentos ou notas fiscais.',
    onboarding:'Acompanhe a preparação do Labs. As alterações são locais e não criam serviços externos.',
    domains:'Identidade das organizações e situação dos domínios públicos.',
    notifications:'Últimos 50 eventos das organizações. A leitura é individual.',
    settings:'Padrões do painel para todos os operadores nos próximos acessos.'
  }
  let current,sequence=0,profile,defaultsApplied=false,returnTo
  const searches=new Map()
  const counter=text(nav.find(n=>n.dataset.office==='notifications'),'small','','office-count')
  counter.setAttribute('aria-hidden','true')
  const empty=(host,message)=>text(host,'p',message,'empty')
  const date=new Intl.DateTimeFormat('pt-BR',{dateStyle:'short',timeStyle:'short'})
  const sum=(rows,field)=>rows.reduce((total,row)=>total+row[field],0)
  function action(host,label,handler,style='hx-btn plain'){
    const button=text(host,'button',label,style)
    button.type='button'
    button.onclick=handler
    return button
  }
  function section(host,title){
    const box=text(host,'section','','hx-panel office-panel')
    const head=text(box,'div','','hx-row office-head')
    text(head,'h2',title)
    const list=text(box,'div','','office-list')
    return {box,head,list}
  }
  function metrics(host,items){
    const group=text(host,'div','','metrics')
    for(const [name,value,info,id] of items){
      const item=text(group,'div','')
      text(item,'span',name)
      text(item,'strong',value).id=id
      text(item,'small',info)
    }
  }
  function open(host,row,label,tab){
    const button=action(host,label+' →',()=>{
      returnTo=button.dataset.origin
      openOrganization(row.id,tab)
    })
    button.dataset.origin=row.id+'-'+tab+'-'+label
    button.setAttribute('aria-label',label+' · '+row.nome)
  }
  function line(host,row,detail,label,tab){
    const item=text(host,'div','','office-item')
    const company=text(item,'div','','office-company')
    orgMakeBadge(company,row.nome.slice(0,2).toUpperCase(),row.cor)
    const name=text(company,'div','')
    text(name,'strong',row.nome)
    text(name,'small',detail)
    const extra=text(item,'div','','office-extra')
    open(item,row,label,tab)
    return extra
  }
  function status(host,value){
    const warning=['pendente','pausada','em_preparacao'].includes(value)
    const state=value==='falha'?'error':warning?'warning':['ativa','vigente'].includes(value)?'success':'info'
    text(host,'span',names[value]||value,'hx-tag').dataset.state=state
  }
  function lookup(title,items,draw,fields){
    const {list,head}=section(body,title)
    const input=text(head,'input','','office-search')
    input.type='search'
    input.placeholder='Buscar na lista'
    input.setAttribute('aria-label','Buscar em '+title)
    input.value=searches.get(current)||''
    input.oninput=()=>{
      searches.set(current,input.value)
      list.replaceChildren()
      const term=hxNormalize(input.value)
      const matches=items.filter(c=>hxNormalize([c.nome,c.endereco,fields(c)].join(' ')).includes(term))
      matches.forEach(c=>draw(list,c))
      if(!matches.length)empty(list,term?'Nenhum resultado para a busca.':'Nenhum registro nesta seção.')
    }
    input.oninput()
  }
  function countEvents(events){
    const unread=events.filter(e=>!e.lido).length
    counter.textContent=unread||''
    counter.hidden=!unread
  }
  function eventsPanel(host,events,short){
    const {list,head}=section(host,short?'Atividade recente':'Eventos da carteira')
    async function mark(items,button){
      button.disabled=true
      const version=sequence
      try{
        await api('executivo/leituras',items.map(e=>e.id))
        if(version!==sequence)return
        items.forEach(e=>e.lido=true)
        countEvents(events)
        draw()
        byId('officeError').textContent=''
      }catch(err){
        if(version===sequence)showError('officeError',err)
      }finally{button.disabled=false}
    }
    const readAll=short?null:action(head,'Marcar todas como lidas',()=>mark(events.filter(e=>!e.lido),readAll))
    if(short)action(head,'Ver todas →',()=>show('notifications'))
    function draw(){
      list.replaceChildren()
      if(readAll)readAll.hidden=events.every(e=>e.lido)
      for(const event of events.slice(0,short?4:50)){
        const item=text(list,'div','','office-item')
        const detail=text(item,'div','')
        text(detail,'strong',event.nome)
        text(detail,'small',event.acao)
        text(item,'small',date.format(new Date(event.instante)))
        if(!short&&!event.lido){
          const read=action(item,'Marcar como lida',()=>mark([event],read))
          read.setAttribute('aria-label','Marcar como lida · '+event.nome+' · '+event.acao)
        }else if(!short)text(item,'small','Lida')
      }
      if(!events.length)empty(list,'Nenhum evento registrado.')
    }
    draw()
  }
  function draw(data){
    body.replaceChildren()
    const details=new Map(data.detalhes.map(d=>[d.id,d]))
    const rows=data.empresas.map(c=>({...c,...details.get(c.id)}))
    const labs=rows.filter(c=>c.labs)
    const pending=labs.filter(c=>c.implantacao!=='ativa')
      .sort((a,b)=>Number(b.implantacao==='falha')-Number(a.implantacao==='falha'))
    const total=sum(rows,'mensalidadeCentavos')
    const subscriptions=sum(labs.filter(c=>c.situacao==='vigente'),'valorPlanoCentavos')
    const maintenance=total-subscriptions
    const projects=sum(rows,'criacao')
    countEvents(data.eventos)
    if(current==='overview'){
      metrics(body,[
        ['Clientes cadastrados',rows.length,labs.length+' com Hexxon Labs','execCustomers'],
        ['Receita mensal vigente',money(total),'Assinaturas e manutenção ativa','execRecurring'],
        ['Implantações em aberto',pending.length,'Pendentes, em preparação ou com falha','execPending']
      ])
      const grid=text(body,'div','','office-grid')
      const tasks=section(grid,'Próximas ações')
      action(tasks.head,'Implantações →',()=>show('onboarding'))
      const issues=[
        ...pending.map(c=>[c,'Implantação · '+names[c.implantacao],'Contrato','contratos']),
        ...rows.filter(c=>c.publico&&!c.verificado).map(c=>[c,'Revisar domínio público','Domínio','identidade']),
        ...labs.filter(c=>!c.acessos&&c.implantacao==='ativa').map(c=>[c,'Sem acesso aceito no portal','Equipe','funcionarios'])
      ]
      for(const [c,detail,label,tab] of issues.slice(0,5))line(tasks.list,c,detail,label,tab)
      if(issues.length>5){
        const more=action(tasks.list,'Ver mais '+(issues.length-5)+' ações',()=>{
          more.remove()
          for(const [c,detail,label,tab] of issues.slice(5))line(tasks.list,c,detail,label,tab)
        })
      }
      if(!issues.length)empty(tasks.list,'Nenhuma pendência de implantação, domínio ou acesso.')
      const revenue=section(grid,'Receita mensal')
      action(revenue.head,'Contratos →',()=>show('commercial'))
      for(const [name,value] of [['Assinaturas',subscriptions],['Manutenção',maintenance]]){
        const group=text(revenue.list,'div','','office-bar')
        const labels=text(group,'div','','hx-row')
        text(labels,'span',name)
        text(labels,'strong',money(value))
        const bar=text(group,'progress','')
        bar.setAttribute('aria-label',name)
        bar.max=total||1
        bar.value=value
      }
      text(revenue.list,'p','Projetos avulsos · '+money(projects)+' em criação, fora da receita mensal.')
      eventsPanel(body,data.eventos,true)
    }
    if(current==='products'){
      const catalog=text(body,'div','','office-products')
      for(const product of data.produtos){
        const card=text(catalog,'div','','hx-panel')
        text(card,'strong',orgProductLabels[product.codigo]?.[0]||product.codigo)
        text(card,'small',product.disponivel?'Disponível':'Em planejamento')
      }
      lookup('Módulos do Labs',labs,(host,c)=>{
        const list=c.modulos.map(m=>orgModuleLabels[m][0]).join(' · ')
        const extra=line(host,c,list||'Nenhum módulo habilitado','Módulos','contratos')
        text(extra,'strong',c.modulos.length+' de '+Object.keys(orgModuleLabels).length)
      },c=>c.modulos.map(m=>orgModuleLabels[m][0]).join(' '))
    }
    if(current==='commercial'){
      metrics(body,[
        ['Assinaturas vigentes',money(subscriptions),'Por mês','execSubscriptions'],
        ['Manutenção ativa',money(maintenance),'Por mês','execMaintenance'],
        ['Criação de projetos',money(projects),'Valor avulso contratado','execProjects']
      ])
      lookup('Contratos por cliente',rows,(host,c)=>{
        const extra=line(host,c,[selection(c),names[c.plano],c.projeto?'Criação '+money(c.criacao):''].filter(Boolean).join(' · '),'Contrato','contratos')
        status(extra,c.situacao)
        text(extra,'strong',money(c.mensalidadeCentavos)+'/mês')
      },c=>[names[c.plano],names[c.situacao],selection(c)].join(' '))
    }
    if(current==='domains'){
      lookup('Identidade por cliente',rows,(host,c)=>{
        const extra=line(host,c,[c.interno,c.publico].filter(Boolean).join(' · '),'Identidade','identidade')
        status(extra,c.publico?(c.verificado?'Verificado':'A verificar'):'Sem domínio público')
      },c=>[c.interno,c.publico].join(' '))
    }
    if(current==='onboarding'){
      lookup('Implantação do Labs',labs,(host,c)=>{
        const extra=line(host,c,[c.origem==='existente'?'Instalação existente':'Nova instalação',
          c.unidades+' unid.',c.modulos.length+' módulos',c.acessos+' acessos aceitos'].join(' · '),'Contrato','contratos')
        status(extra,c.implantacao)
        open(extra,c,'Equipe','funcionarios')
      },c=>names[c.implantacao])
    }
    if(current==='notifications')eventsPanel(body,data.eventos,false)
    if(current==='settings')settings(data.preferencias)
  }
  function setDefaults(value){
    clientList.size=value.pagina
    document.body.classList.toggle('compact',value.compacto)
    byId('density').setAttribute('aria-pressed',String(value.compacto))
  }
  function settings(initial){
    const {list}=section(body,'Preferências gerais')
    const form=text(list,'form','','office-settings')
    const size=text(form,'label','Clientes por página')
    const select=text(size,'select','')
    for(const amount of [5,10,25,50])select.add(new Option(String(amount),String(amount)))
    select.value=initial.pagina
    const label=text(form,'label','','check')
    const compact=text(label,'input','')
    compact.type='checkbox'
    compact.checked=initial.compacto
    text(label,'span','Iniciar com listas compactas')
    const message=text(form,'p','')
    message.setAttribute('role','status')
    const submit=text(text(form,'div','','hx-actions'),'button','Salvar preferências','primary')
    let revision=initial.revisao
    form.onsubmit=async event=>{
      event.preventDefault()
      if(submit.disabled)return
      submit.disabled=true
      message.textContent='Salvando…'
      try{
        const saved=await api('executivo/preferencias',{pagina:Number(select.value),compacto:compact.checked,revisao:revision},'PUT')
        defaultsApplied=true
        revision=saved.revisao
        setDefaults(saved)
        message.textContent='Preferências salvas.'
      }catch{
        message.textContent='Não foi possível salvar. Atualize a tela e confira a revisão antes de repetir.'
      }finally{submit.disabled=false}
    }
  }
  function origin(){
    return nav.find(n=>n.dataset.office===current)?.querySelector('span').textContent
  }
  function leave(){
    sequence++
    current=null
    byId('office').hidden=true
    nav.forEach(button=>button.removeAttribute('aria-current'))
  }
  async function show(key,restore=false){
    const active=nav.find(button=>button.dataset.office===key)
    if(!active||active.hidden)return
    const version=++sequence
    current=key
    showRail(false)
    for(const name of ['intel','customers','organization','team','account','density'])byId(name).hidden=true
    byId('passwordForm').reset()
    byId('accessError').textContent=''
    byId('officeError').textContent=''
    byId('office').hidden=false
    byId('officeTitle').textContent=byId('pageTitle').textContent=origin()
    byId('officeSubtitle').textContent=subtitles[key]
    byId('officeNew').hidden=profile==='CONSULTA'||!['overview','onboarding'].includes(key)
    for(const button of byId('accessNav').querySelectorAll('[aria-current]'))button.removeAttribute('aria-current')
    active.setAttribute('aria-current','page')
    byId('officeTitle').focus({preventScroll:true})
    window.scrollTo(0,0)
    body.textContent='Carregando dados…'
    body.setAttribute('aria-busy','true')
    try{
      const data=await api('executivo')
      if(!defaultsApplied){
        defaultsApplied=true
        setDefaults(data.preferencias)
      }
      if(version!==sequence)return
      draw(data)
      if(restore)Array.from(body.querySelectorAll('[data-origin]')).find(b=>b.dataset.origin===returnTo)?.focus()
    }catch{
      if(version!==sequence)return
      body.replaceChildren()
      byId('officeError').textContent='Não foi possível consultar a carteira. Tente Atualizar.'
    }finally{
      if(version===sequence)body.setAttribute('aria-busy','false')
    }
  }
  function start(role){
    profile=role
    for(const button of nav){
      button.hidden=button.dataset.office==='settings'&&role!=='ADMIN'
      button.onclick=()=>show(button.dataset.office)
    }
    byId('officeRefresh').onclick=()=>show(current)
    byId('officeNew').onclick=async()=>{
      const labs=current==='onboarding'
      await openPage('customers')
      if(!byId('customers').hidden&&!byId('new').disabled){
        byId('new').click()
        if(labs){
          fields.labs.checked=true
          syncFields()
        }
      }
    }
    show('overview')
  }
  return {start,leave,origin,back:()=>show(current,true)}
})()

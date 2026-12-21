'use strict'
const intelligence=(()=>{
  const select=byId('intelOrg'),host=byId('intelBody'),status=byId('intelStatus'),modal=byId('intelDialog')
  const usd=n=>(n/1e6).toLocaleString('pt-BR',{style:'currency',currency:'USD',maximumFractionDigits:6})
  const date=s=>new Date(s).toLocaleDateString('pt-BR',{timeZone:'UTC'})
  let version=0
  const clear=()=>{byId('intelKey').value=byId('intelPass').value=''}
  dialog.addEventListener('close',clear)
  modal.onclose=()=>modal.replaceChildren()
  window.addEventListener('pagehide',()=>{clear();modal.close();modal.replaceChildren()})
  byId('intelNav').onclick=()=>openPage('intel')
  async function configureNew(id){
    if(byId('intelSetup').hidden)return ''
    try{
      await api('intelligence/'+id,{ativa:true,equipe:true,recepcao:false,revisao:0,
        limite:Math.round(byId('intelLimit').valueAsNumber*1e6),chave:byId('intelKey').value,senha:byId('intelPass').value},'PUT')
      return 'Hexxon Intelligence configurada. O uso começa com o Labs ativo.'
    }catch(e){return 'Cliente salvo. Ativação pendente. '+e.message+' Confira em Hexxon Intelligence.'}
    finally{clear()}
  }
  function button(parent,label,action,css=''){
    const b=text(parent,'button',label,'hx-btn '+css)
    b.type='button'
    b.onclick=async()=>{
      b.disabled=true
      try{await action()}catch(e){status.textContent=e.message}
      finally{b.disabled=false}
    }
    return b
  }
  function configure(o){
    modal.replaceChildren()
    const f=text(modal,'form','','intel-stack')
    text(f,'h2',o.nome,'').id='intelTitle'
    function field(label,type,value,required=false){
      const l=text(f,'label',label,type==='checkbox'?'check':'hx-field')
      const i=text(l,'input','')
      i.type=type;i.required=required;i.autocomplete='off'
      if(type==='checkbox'){l.prepend(i);i.checked=value}
      else i.value=value??''
      return i
    }
    const enabled=field('Habilitar Hexxon Intelligence','checkbox',o.ativa)
    const team=field('Equipe, análises e planos','checkbox',o.equipe??true)
    const reception=field('Recepção e WhatsApp · texto, áudio e fotos','checkbox',o.recepcao)
    text(f,'small','Ative apenas canais autorizados a processar dados com a OpenAI. Na homologação use dados fictícios.')
    const limit=field('Limite mensal em US$','number',o.limite?o.limite/1e6:'',true)
    limit.min='0.01';limit.step='0.01';limit.max='1000000'
    const rate=field('Câmbio estimado · R$ por dólar','number',o.cambio)
    rate.step='0.0001';rate.min='0.0001'
    const sender=field('Remetente profissional verificado','email',o.remetente)
    const key=field(o.versao?'Substituir chave OpenAI · deixe em branco para manter':'Chave do projeto OpenAI','password','',!o.versao)
    const password=field('Sua senha de administrador','password','',true)
    const warning=text(f,'p','')
    warning.setAttribute('role','alert')
    const actions=text(f,'div','','hx-actions')
    button(actions,'Cancelar',()=>modal.close())
    const save=text(actions,'button','Salvar configuração','hx-btn primary')
    f.onsubmit=async e=>{
      e.preventDefault()
      save.disabled=true
      try{
        const request=api('intelligence/'+o.id,{revisao:o.revisao,ativa:enabled.checked,equipe:team.checked,
          recepcao:reception.checked,limite:Math.round(limit.valueAsNumber*1e6),cambio:rate.value?rate.valueAsNumber:null,
          remetente:sender.value.trim(),chave:key.value,senha:password.value},'PUT')
        key.value=password.value=''
        await request
        if(f.isConnected)modal.close()
        await load('Configuração salva.')
      }catch(err){warning.textContent=err.message}
      finally{save.disabled=false}
    }
    modal.showModal()
  }
  function panel(parent,title){
    const el=text(parent,'section','','hx-panel intel-stack')
    text(el,'h2',title)
    return el
  }
  function row(parent,name,amount){
    const r=text(parent,'div','','hx-row intel-row')
    text(r,'span',name)
    text(r,'strong',amount)
  }
  async function load(msg=''){
    const v=++version
    status.textContent='Consultando consumo…'
    host.replaceChildren()
    try{
      const {instituicoes:orgs,cofre}=await api('intelligence')
      if(v!==version)return
      const id=select.value
      select.replaceChildren(...orgs.map(x=>new Option(x.nome,x.id,false,x.id===id)))
      if(!orgs.length){status.textContent='Cadastre uma instituição com Hexxon Labs para começar.';return}
      const o=orgs.find(x=>x.id===select.value)
      const {operacoes,eventos}=await api('intelligence/'+o.id)
      if(v!==version)return
      status.textContent=msg||(!cofre?'Cofre indisponível. A integração externa aguarda configuração no servidor.':'')
      const risks=orgs.filter(x=>x.ativa&&x.limite&&x.previsao>x.limite&&!x.concluida_em)
      if(risks.length){
        const alert=text(host,'div','','hx-panel hx-row')
        text(alert,'strong','Previsão acima do limite · '+risks.length)
        for(const x of risks)button(alert,x.nome,()=>{select.value=x.id;return load()},'plain')
      }
      const stats=text(host,'div','','intel-stats')
      for(const [label,n] of [['Carteira · '+orgs.length+' instituições',orgs.reduce((s,x)=>s+x.gasto,0)],
        ['Consumo estimado',o.gasto],['Reservado',o.reserva],['Disponível',o.limite==null?null:Math.max(0,o.limite-o.gasto-o.reserva)]]){
        const card=text(stats,'div','','hx-panel')
        text(card,'small',label);text(card,'strong',n==null?'—':usd(n))
      }
      const cols=text(host,'div','','intel-grid')
      const left=text(cols,'div','','intel-stack'),right=text(cols,'div','','intel-stack')
      const summary=panel(left,o.nome)
      const active=o.ativa&&o.vigente&&cofre
      const badge=text(summary,'span',active?'Ativa':o.ativa?'Aguardando ativação':o.versao?'Pausada':'Sem configuração','hx-tag')
      if(active)badge.dataset.state='success'
      row(summary,'Equipe e gestão',usd(o.gasto-o.externo))
      row(summary,'Recepção e WhatsApp',usd(o.externo))
      row(summary,'Limite mensal interno',o.limite?usd(o.limite):'—')
      if(o.limite){
        const meter=text(summary,'progress','')
        meter.setAttribute('aria-label','Consumo e reservas')
        meter.max=o.limite;meter.value=o.gasto+o.reserva
        text(summary,'small',((o.gasto+o.reserva)*100/o.limite).toFixed(1).replace('.',',')+'% comprometido · Credencial v'+o.versao)
      }
      if(o.plano)button(summary,'Gerenciar integração',()=>configure(o),'primary')
      const plan=panel(right,'Plano de manutenção')
      row(plan,'Mensalidade contratada',o.plano?money(o.mensalidade):'Sem referência')
      if(o.cambio){
        const cost=Math.round(o.gasto*o.cambio/10000)
        row(plan,'Custo estimado da IA',cost===0&&o.gasto>0?'< R$ 0,01':money(cost))
        if(o.mensalidade){
          row(plan,'Parcela da mensalidade',(o.gasto*o.cambio/100/o.mensalidade).toLocaleString('pt-BR',{maximumFractionDigits:3})+'%')
          row(plan,'Antes das demais despesas',money(o.mensalidade-cost))
        }
        text(plan,'small','Câmbio de '+date(o.data_cambio)+' · US$ 1 = R$ '+o.cambio.toLocaleString('pt-BR'))
      }else text(plan,'p','Informe o câmbio para estimar o custo em reais.')
      text(plan,'p','A Hexxon absorve o consumo. Não há cobrança adicional ao cliente.','hx-notice')
      const forecast=panel(right,'Previsão de fechamento')
      row(forecast,'Ao ritmo atual',usd(o.previsao))
      text(forecast,'small','Média diária do mês × dias no mês, sem reservas. Valores estimados sujeitos à conferência com o provedor.')
      if(o.versao){
        text(forecast,'p',o.concluida_em?'Revisão concluída.':o.prazo?'Operações · Revisar até '+date(o.prazo):'Confira tentativas repetidas e o custo por canal antes de ajustar o limite.')
        if(!o.concluida_em)button(forecast,o.prazo?'Concluir revisão':'Criar tarefa de revisão',async()=>{
          await api('intelligence/'+o.id+'/revisao?concluir='+Boolean(o.prazo),{})
          await load('Revisão atualizada.')
        })
      }
      const usage=panel(left,'Atividade por operação')
      if(!operacoes.length)text(usage,'p','Nenhuma tentativa neste mês.')
      for(const x of operacoes){
        const d=text(usage,'details','','hx-review')
        text(d,'summary',[x.canal,x.operacao,x.modelo,usd(x.custo)].join(' · '))
        text(d,'p',[x.modelo,x.estado,x.total+' tentativas'].join(' · '))
        text(d,'small',x.entrada+' tokens de entrada · '+x.saida+' de saída · '+usd(x.reserva)+' reservados')
        text(d,'p',new Date(x.ultima).toLocaleString('pt-BR')+' · '+(x.unidade_id||'Organização'))
      }
      if(eventos.length){
        const audit=panel(right,'Histórico administrativo')
        for(const x of eventos)text(audit,'small',[date(x.instante),x.autor,x.acao].join(' · '))
      }
    }catch(e){if(v===version)status.textContent=e.message}
  }
  select.onchange=()=>load()
  return {load,configureNew}
})()

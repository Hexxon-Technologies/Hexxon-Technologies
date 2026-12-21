'use strict'

// A área administrativa da Hexxon não é carregada pelo portal.
async function intelligenceLabs(host){
  const path=labsPath()+'assistente/'
  const live=()=>host.isConnected&&path===labsPath()+'assistente/'
  const el=cqAdd
  function action(parent,label,run,style=''){
    const b=cqButton(parent,label,async()=>{
      if(!live())return
      b.disabled=true
      try{await run()}catch(e){if(live())status.textContent=e.message}
      finally{b.disabled=false}
    })
    b.className='hx-btn '+style
    return b
  }
  const status=el(host,'p','','ia-aviso')
  status.setAttribute('role','status')
  try{
    const units=await api(path+'unidades')
    if(!units.length||!live()){host.remove();return}
    const unit=el(host,'select')
    unit.setAttribute('aria-label','Unidade de relacionamento')
    units.forEach(u=>unit.add(new Option(u.nome,u.id)))
    unit.hidden=units.length<2
    const content=el(host,'div','','ia-lista')
    unit.onchange=()=>load().catch(e=>status.textContent=e.message)
    async function load(message=''){
      const unidade=unit.value
      content.replaceChildren()
      const r=await api(path+'planos?unidade='+unidade)
      if(!live()||unit.value!==unidade)return
      if(!r.ativa){host.remove();return}
      status.textContent=message
      el(content,'strong','Relacionamento médico')
      el(content,'small','Recepção · Requisições lançadas no CompuLab. Confira a cobertura antes de contatar alguém.')
      if(!r.planos.length)el(content,'p','Nenhuma pausa identificada nos contatos verificados.')
      async function send(op,body,msg){
        if(!live()||unidade!==unit.value)return
        await api(path+op,{...body,unidade})
        if(live()&&unidade===unit.value)await load(msg)
      }
      function field(box,label,value='',type='text'){
        const l=el(box,'label',label,type==='checkbox'?'hx-confirm':'hx-field')
        const i=el(l,type==='textarea'?'textarea':'input','')
        if(type==='checkbox'){i.type=type;l.prepend(i);i.checked=Boolean(value)}
        else {if(type==='textarea')i.rows=7;else i.type=type;i.value=value}
        return i
      }
      for(const p of r.planos){
        const box=el(content,'article','','ia-item')
        el(box,'strong',p.nome+' · '+p.crm)
        if(p.estado==='REVISAO'){
          el(box,'p',p.dias+' dias sem novas requisições · '+p.anteriores+' registros na janela anterior de seis semanas.')
          const d=el(box,'details','','hx-review')
          el(d,'summary','Revisar plano de contato')
          el(d,'p','Oferecer apoio, enviar uma mensagem e conferir o retorno em sete dias.')
          el(d,'p','De '+(r.remetente||'remetente pendente')+' para '+p.email)
          if(r.envio){
            const subject=field(d,'Assunto','Apoio da equipe do laboratório')
            const body=field(d,'Mensagem','Olá, '+p.nome+'.\n\nPodemos ajudar sua equipe com horários, coleta ou canais de atendimento? Estamos à disposição.\n\nSe preferir não receber essas mensagens, avise por este canal.','textarea')
            subject.maxLength=140;body.maxLength=1800
            el(d,'small','Não inclua informações de pacientes. A homologação deve usar apenas destinatários de teste.')
            const confirm=field(d,'Conferi o histórico, o contato profissional, a autorização e o conteúdo.',false,'checkbox')
            const b=action(d,'Confirmar e enviar e-mail',()=>send('plano',{plano:p.id,acao:'enviar',
                assunto:subject.value,corpo:body.value,destinatario:p.email,remetente:r.remetente,
                revisao:p.revisao,cobertura:confirm.checked},'Mensagem em fila. Atualize para conferir o estado.'),'primary')
            b.disabled=true
            confirm.onchange=()=>b.disabled=!confirm.checked
            subject.oninput=body.oninput=()=>{confirm.checked=false;b.disabled=true}
          }else el(d,'p','Envio indisponível. A Hexxon precisa configurar o canal de e-mail.')
          action(d,'Dispensar sugestão',()=>send('plano',{plano:p.id,acao:'dispensar'},'Sugestão dispensada.'),'plain')
        }else{
          const labels={ACEITO:'Aceito pelo provedor',FILA:'Na fila',ENVIANDO:'Enviando',INCERTO:'Conferir com o provedor antes de agir',BLOQUEADO:'Envio bloqueado',ERRO:'Falha no envio',DISPENSADO:'Dispensado',RETORNO:'Resposta registrada',ENCERRADO:'Nova requisição registrada'}
          el(box,'small',labels[p.estado]||p.estado,'hx-tag')
          if(p.estado==='ACEITO'){
            el(box,'p',p.revisar?'Conferir retorno hoje':'Revisar em '+localDate(p.acompanhar))
            action(box,'Registrar resposta recebida',()=>send('plano',{plano:p.id,acao:'retorno'},'Acompanhamento encerrado.'))
          }
        }
      }
      const contacts=el(content,'details','','hx-review')
      el(contacts,'summary','Contatos profissionais · '+r.contatos.length)
      const select=el(contacts,'select')
      select.setAttribute('aria-label','Contato profissional')
      select.add(new Option('Novo contato',''))
      r.contatos.forEach(c=>select.add(new Option(c.nome+' · '+c.crm,c.id)))
      const name=field(contacts,'Nome conforme a requisição')
      const crm=field(contacts,'CRM com UF · Ex. RS12345')
      const email=field(contacts,'E-mail profissional verificado','','email')
      const opt=field(contacts,'Contato permitido para relacionamento',false,'checkbox')
      const current=()=>r.contatos.find(c=>c.id===select.value)
      select.onchange=()=>{
        const c=current()
        name.value=c?.nome||'';crm.value=c?.crm||'';crm.readOnly=!!c;email.value=c?.email||'';opt.checked=!!c?.permitido
      }
      action(contacts,'Salvar contato',()=>send('contato',{nome:name.value,crm:crm.value,email:email.value,
        permitido:opt.checked,revisao:current()?.revisao||0},'Contato atualizado.'))
      action(content,'Atualizar planos',()=>load(),'plain')
    }
    await load()
  }catch(e){if(live())status.textContent=e.message}
}

// Os botões utilizam os mesmos serviços e revisões das telas de origem.
async function intelligenceActions(host,question,unidade){
  const path=labsPath()
  const q=question.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'')
  const live=()=>host.isConnected&&path===labsPath()
  const el=cqAdd
  function field(d,label,type='date',value=''){
    const l=el(d,'label',label,'hx-field')
    const f=el(l,type==='select'?'select':'input','')
    if(type!=='select'){f.type=type;f.value=value}
    return f
  }
  function button(d,label,fn){
    const b=cqButton(d,label,async()=>{
      if(!live())return
      b.disabled=true
      try{await fn()}catch(e){el(d,'p',e.message);b.disabled=false}
    })
    b.className='hx-btn primary'
    return b
  }
  if(/relatorio|pdf/.test(q)){
    const r=await api(path+'relatorios/painel?unidade='+unidade)
    if(!live())return
    const box=el(host,'div','','ia-lista')
    const model=field(box,'Modelo autorizado','select')
    for(const m of r.modelos)model.add(new Option(m.titulo,m.codigo))
    const candidate=r.modelos.find(m=>['manutencao','estoque','temperatura','cq'].some(a=>q.includes(a)&&m.codigo.includes(a)))
    if(candidate)model.value=candidate.codigo
    const date=new Date(r.hoje+'T12:00:00Z')
    date.setUTCDate(date.getUTCDate()-6)
    const from=field(box,'Início','date',date.toISOString().slice(0,10))
    const to=field(box,'Fim','date',r.hoje)
    const b=button(box,'Gerar prévia PDF',async()=>{
      const blob=await api(path+'relatorios/previa',{unidade,modelo:model.value,inicio:from.value,fim:to.value,etiqueta:''},true)
      if(!live())return
      const a=document.createElement('a')
      a.href=URL.createObjectURL(blob);a.download='previa.pdf';a.click()
      setTimeout(()=>URL.revokeObjectURL(a.href),30000)
      b.disabled=false
    })
  }
  if(/entrada|adicion|recebi/.test(q)&&/estoque|reagente|lote|frasco/.test(q)){
    const r=await api(path+'rotinas/reagentes?unidade='+unidade)
    if(!live())return
    const list=r.itens.filter(x=>!x.encerrado&&x.prazo>=r.hoje)
    if(!list.length){el(host,'p','Sem lote ativo dentro da validade para receber entrada.');return}
    const box=el(host,'div','','ia-lista')
    const sel=field(box,'Lote de destino','select')
    for(const x of list)sel.add(new Option(x.codigo+' · '+x.nome,x.id))
    const found=list.filter(x=>q.includes(x.codigo.toLowerCase()))
    if(found.length===1)sel.value=found[0].id
    const qty=field(box,'Frascos recebidos','number',q.match(/(\d+)\s*frasc/)?.[1]||'')
    qty.min='1';qty.step='1'
    const preview=el(box,'div','','ia-lista')
    function review(){
      preview.replaceChildren()
      const x=list.find(x=>x.id===sel.value),quantidade=qty.valueAsNumber
      if(!Number.isSafeInteger(quantidade)||quantidade<=0)return
      const envio=crypto.randomUUID()
      el(preview,'p',x.codigo+' · saldo de '+x.saldo+' para '+(x.saldo+quantidade))
      button(preview,'Confirmar entrada de '+quantidade+' frascos',async()=>{
        sel.disabled=qty.disabled=true
        try{
          const receipt=await api(path+'rotinas/reagentes',{envio,unidade,id:x.id,revisao:x.revisao,acao:'entrada',quantidade,nota:'Entrada confirmada via Hexxon Intelligence'})
          if(live())box.replaceChildren(document.createTextNode('Entrada registrada · '+receipt.id))
        }finally{sel.disabled=qty.disabled=false}
      })
    }
    sel.onchange=qty.oninput=review
    review()
  }
  if(/reagend|remarc|agend.*manutenc/.test(q)){
    const r=await api(path+'rotinas/equipamentos?unidade='+unidade)
    if(!live())return
    const list=r.itens.filter(x=>!x.anulada&&!x.encerrado)
    if(!list.length){el(host,'p','Não há manutenção aberta nesta unidade.');return}
    const box=el(host,'div','','ia-lista')
    const sel=field(box,'Equipamento','select')
    for(const x of list)sel.add(new Option(x.codigo+' · '+x.nome,x.id))
    const match=list.filter(x=>q.includes(x.codigo.toLowerCase()))
    if(match.length===1)sel.value=match[0].id
    const date=field(box,'Nova data')
    const parts=q.match(/\b(\d{1,2})\/(\d{1,2})\/(\d{4})\b/)
    if(parts)date.value=parts[3]+'-'+parts[2].padStart(2,'0')+'-'+parts[1].padStart(2,'0')
    const preview=el(box,'div','','ia-lista')
    function review(){
      preview.replaceChildren()
      const item=list.find(x=>x.id===sel.value),prazo=date.value
      if(!prazo||item.prazo===prazo)return
      const envio=crypto.randomUUID()
      el(preview,'p',item.codigo+' · de '+(item.prazo?localDate(item.prazo):'sem data')+' para '+localDate(prazo))
      button(preview,'Confirmar reagendamento de '+item.codigo,async()=>{
        sel.disabled=date.disabled=true
        try{
          const receipt=await api(path+'rotinas/equipamentos',{envio,unidade,id:item.id,revisao:item.revisao,acao:'agendar',prazo,nota:'Reagendamento confirmado pela equipe via Hexxon Intelligence'})
          if(live())box.replaceChildren(document.createTextNode('Reagendado · '+localDate(prazo)+' · Ficha '+receipt.id))
        }finally{sel.disabled=date.disabled=false}
      })
    }
    sel.onchange=date.oninput=review
    review()
  }
}

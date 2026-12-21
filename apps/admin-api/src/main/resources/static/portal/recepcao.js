'use strict'

const recepcao=(()=>{
  const STATUS={
    PENDENTE:['Pendente','warning'],
    AGUARDANDO_COMPLEMENTO:['Aguardando complemento','warning'],
    EM_DIGITACAO:['Em digitação',''],
    LANCADO_COMPULAB:['Lançado no CompuLab','success'],
    CANCELADO:['Cancelado','error']
  }
  const MODOS_CHAT={
    AGUARDANDO_HUMANO:['Aguardando humano','error'],
    HUMANO_ATIVO:['Atendimento humano','warning'],
    IA_ATIVA:['IA ativa','success'],
    ENCERRADA:['Encerrada','']
  }
  const MOD={PARTICULAR:'Particular',CONVENIO:'Convênio',SUS:'SUS'}
  const CAT={REQUISICAO:'Requisição médica',CARTEIRINHA:'Carteirinha',CARTAO_SUS:'Cartão SUS',DOCUMENTO:'Documento',OUTRO:'Outro'}
  const ORIGEM={PACIENTE:'Paciente',IA:'Hexxon Intelligence',HUMANO_PAINEL:'Recepção (Painel)',HUMANO_CELULAR:'Recepção (Celular)',SISTEMA:'Sistema'}

  let state=null,tab='marcacoes',selectedChat=null,chatFilter='',pollTimer=null,soundOn=false,lastAlertKey=''

  const el=id=>document.getElementById(id)
  const brDate=d=>d?d.split('-').reverse().join('/'):'—'
  const brTime=t=>t?String(t).slice(0,5):'—'
  const brMoney=c=>c==null?'—':'R$ '+(Number(c)/100).toLocaleString('pt-BR',{minimumFractionDigits:2,maximumFractionDigits:2})
  const brWhen=t=>t?new Date(t).toLocaleString('pt-BR',{timeZone:'America/Sao_Paulo',day:'2-digit',month:'2-digit',hour:'2-digit',minute:'2-digit'}):'—'

  function add(parent,tag,text='',cls='') {
    const node=document.createElement(tag)
    if (cls) node.className=cls
    if (text!=='' && text!=null) node.textContent=text
    parent.append(node)
    return node
  }
  function btn(parent,label,fn,cls='') {
    const b=add(parent,'button',label,'hx-btn '+(cls||''))
    b.type='button'
    b.onclick=fn
    return b
  }
  function tag(parent,text,st='') {
    const s=add(parent,'span',text,'hx-tag')
    if (st) s.dataset.state=st
    return s
  }
  function beep() {
    if (!soundOn) return
    try {
      const Ctx=window.AudioContext || window.webkitAudioContext
      if (!Ctx) return
      const ctx=new Ctx()
      const osc=ctx.createOscillator(),gain=ctx.createGain()
      osc.type='sine';osc.frequency.value=880;gain.gain.value=0.06
      osc.connect(gain);gain.connect(ctx.destination)
      osc.start();osc.stop(ctx.currentTime+0.16)
    } catch {}
  }
  function notify(title,body) {
    beep()
    if (soundOn && 'Notification' in window && Notification.permission==='granted') {
      try { new Notification(title,{body}) } catch {}
    }
  }
  function setNotice(msg) { el('recNotice').textContent=msg||'' }
  function ctxPath() { return 'contextos/'+byId('context').value+'/produtos/labs/recepcao' }

  function updateNavBadge(contadores) {
    const badge=el('recepcaoBadge')
    if (!badge) return
    const total=(contadores?.pendentes||0)+(contadores?.aguardandoHumano||0)
    badge.hidden=total===0
    badge.textContent=total>99?'99+':String(total)
  }

  function reset() {
    if (pollTimer) { clearInterval(pollTimer); pollTimer=null }
    state=null;selectedChat=null;lastAlertKey=''
    el('recWork').hidden=true
    setNotice('')
    updateNavBadge(null)
  }

  function switchTab(next) {
    tab=next
    for (const b of document.querySelectorAll('#recTabs [data-rec-tab]'))
      b.setAttribute('aria-pressed',String(b.dataset.recTab===tab))
    for (const name of ['marcacoes','conversas','agenda','precos','config'])
      el('recPanel_'+name).hidden=tab!==name
    if (state) renderActiveTab()
  }

  async function load(unitId,agendaDate,silent=false) {
    const params=new URLSearchParams()
    if (unitId) params.set('unidade',unitId)
    if (agendaDate) params.set('data',agendaDate)
    const data=await api(ctxPath()+'/painel'+(params.size?'?'+params:''))
    const prevKey=lastAlertKey
    state=data
    const alertKey=data.contadores.pendentes+':'+data.contadores.aguardandoHumano
    if (silent && prevKey && alertKey!==prevKey && (data.contadores.aguardandoHumano>0 || data.contadores.pendentes>0)) {
      notify('Hexxon Labs · Recepção',
        data.contadores.aguardandoHumano+' conversa(s) aguardando humano · '+data.contadores.pendentes+' marcação(ões) pendente(s).')
    }
    lastAlertKey=alertKey
    updateNavBadge(data.contadores)

    const unitSel=el('recUnit')
    unitSel.replaceChildren(...data.unidades.map(u=>new Option(u.nome,u.id)))
    unitSel.value=data.unidade
    unitSel.parentElement.hidden=data.unidades.length===1
    el('recAgendaDate').value=data.dataAgenda
    renderStats()
    renderActiveTab()
  }

  function renderStats() {
    const host=el('recStats')
    host.replaceChildren()
    const c=state.contadores
    const items=[
      ['Marcações pendentes',c.pendentes,'marcacoes','PENDENTE',c.pendentes>0],
      ['Aguardando humano (Chat)',c.aguardandoHumano,'conversas','AGUARDANDO_HUMANO',c.aguardandoHumano>0],
      ['Em digitação / complemento',c.emDigitacao+c.aguardandoComplemento,'marcacoes','ANDAMENTO',false],
      ['Lançadas no CompuLab hoje',c.lancadosHoje,'marcacoes','LANCADO_COMPULAB',false]
    ]
    for (const [label,val,destTab,filterVal,alert] of items) {
      const b=add(host,'button')
      b.type='button'
      if (alert) b.dataset.alert='true'
      add(b,'span',label)
      add(b,'strong',String(val))
      b.onclick=()=>{
        if (destTab==='marcacoes') {
          el('recFilterStatus').value=filterVal==='ANDAMENTO'?'ATIVAS':filterVal
        }
        switchTab(destTab)
      }
    }
  }

  function renderActiveTab() {
    if (tab==='marcacoes') renderMarcacoes()
    else if (tab==='conversas') renderConversas()
    else if (tab==='agenda') renderAgenda()
    else if (tab==='precos') renderPrecos()
    else if (tab==='config') renderConfig()
  }

  function renderMarcacoes() {
    const list=el('recMarcacoesList')
    list.replaceChildren()
    const q=(el('recSearch').value||'').trim().toLowerCase()
    const st=el('recFilterStatus').value
    const mod=el('recFilterMod').value
    const items=state.marcacoes.filter(m=>{
      if (st==='ATIVAS' && !['PENDENTE','EM_DIGITACAO','AGUARDANDO_COMPLEMENTO'].includes(m.status)) return false
      if (st && st!=='ATIVAS' && m.status!==st) return false
      if (mod && m.modalidade!==mod) return false
      if (q) {
        const hay=[m.pacienteNome,m.cpf,m.celular,m.convenioNome,m.registroCompulab,m.medicoNome].join(' ').toLowerCase()
        if (!hay.includes(q)) return false
      }
      return true
    })
    el('recMarcacoesCount').textContent=items.length+(items.length===1?' marcação':' marcações')
    if (!items.length) {
      add(list,'p','Nenhuma marcação corresponde aos filtros atuais.')
      return
    }
    for (const m of items) {
      const row=add(list,'div','','rec-row')
      const col1=add(row,'div')
      add(col1,'strong',m.pacienteNome)
      const modLabel=MOD[m.modalidade]||m.modalidade
      const convExtra=m.convenioNome && m.convenioNome.toLowerCase()!==modLabel.toLowerCase() ? m.convenioNome : ''
      const sub=[modLabel,convExtra,m.cpf?'CPF '+m.cpf:'',m.celular].filter(Boolean).join(' · ')
      add(col1,'small',sub)
      const tags=add(col1,'div','','rec-tags')
      const [stLabel,stKind]=STATUS[m.status]||[m.status,'']
      tag(tags,stLabel,stKind)
      if (m.coletaDomiciliar) tag(tags,'Coleta domiciliar (CDom)')
      if (m.urgente) tag(tags,'Urgente','error')
      if (m.anexos.length) tag(tags,m.anexos.length+(m.anexos.length===1?' foto':' fotos'),'success')
      if (m.aceiteLgpdEm) tag(tags,'LGPD OK','success')

      const col2=add(row,'div')
      add(col2,'strong',brDate(m.dataAgendada)+' · '+brTime(m.horaAgendada))
      add(col2,'small',m.exames.length?m.exames.length+' exame(s) identificado(s)':'Conferir requisição')

      const col3=add(row,'div')
      if (m.modalidade==='PARTICULAR' && m.orcamentoEstimadoCentavos!=null) {
        add(col3,'strong',brMoney(m.orcamentoEstimadoCentavos))
        add(col3,'small','Estimativa particular')
      } else if (m.registroCompulab) {
        add(col3,'strong','CompuLab #'+m.registroCompulab)
        add(col3,'small',m.lancadoPorNome?('Por '+m.lancadoPorNome):'Lançado')
      } else if (m.digitandoPorNome) {
        add(col3,'strong',m.digitandoPorNome)
        add(col3,'small','Em digitação')
      } else {
        add(col3,'small','Criada em '+brWhen(m.criadoEm))
      }

      const actions=add(row,'div','','hx-group')
      btn(actions,'Abrir ficha CompuLab',()=>openCompuLabSheet(m),'primary')
    }
  }

  function copyField(parent,label,val) {
    const text=val==null || String(val).trim()==='' ? '' : String(val).trim()
    const item=add(parent,'div','','rec-copy-item')
    const box=add(item,'div')
    add(box,'small',label)
    add(box,'strong',text || 'Não informado')
    if (text) {
      const b=btn(item,'Copiar',async ()=>{
        try {
          await navigator.clipboard.writeText(text)
          b.textContent='Copiado!'
          setTimeout(()=>{ b.textContent='Copiar' },1400)
        } catch {
          setNotice('Não foi possível copiar automaticamente neste navegador.')
        }
      },'rec-copy-btn')
      b.setAttribute('aria-label','Copiar '+label)
    }
  }

  function openDialog(title,subtitle,wide=false) {
    const dlg=el('recDialog')
    dlg.classList.toggle('rec-wide',wide)
    el('recDialogTitle').textContent=title
    el('recDialogSub').textContent=subtitle||''
    el('recDialogBody').replaceChildren()
    el('recError').textContent=''
    if (!dlg.open) dlg.showModal()
    return el('recDialogBody')
  }

  function closeDialog() {
    const dlg=el('recDialog')
    if (dlg.open) dlg.close()
  }

  function openCompuLabSheet(m) {
    const modLabel=MOD[m.modalidade]||m.modalidade
    const convExtra=m.convenioNome && m.convenioNome.toLowerCase()!==modLabel.toLowerCase() ? m.convenioNome : ''
    const body=openDialog(
      'Ficha CompuLab · '+m.pacienteNome,
      [modLabel,convExtra,brDate(m.dataAgendada)+' às '+brTime(m.horaAgendada)].filter(Boolean).join(' · '),
      true
    )
    const grid=add(body,'div','','rec-compulab-grid')

    // Coluna esquerda: fotos + ações de anexo
    const left=add(grid,'div')
    const photoPanel=add(left,'div','','rec-copy-section')
    add(photoPanel,'h3','Fotos da requisição e documentos ('+m.anexos.length+')')
    const thumbs=add(photoPanel,'div','','rec-thumbs')
    const stage=add(photoPanel,'div','','rec-photo-stage')
    const tools=add(photoPanel,'div','','hx-group')
    let rot=0,zoom=false,currentAnexo=m.anexos[0]||null

    function renderStage() {
      stage.replaceChildren()
      tools.replaceChildren()
      if (!currentAnexo) {
        add(stage,'p','Nenhuma foto anexada ainda.')
        return
      }
      const imgUrl='/portal/api/'+ctxPath()+'/anexos/'+currentAnexo.id+'?unidade='+state.unidade
      const img=add(stage,'img')
      img.alt=(CAT[currentAnexo.categoria]||currentAnexo.categoria)+' · '+currentAnexo.nome
      img.src=imgUrl
      img.className=(rot?'rot-'+rot:'')+(zoom?' zoom-2':'')
      btn(tools,'Girar 90°',()=>{ rot=(rot+90)%360; renderStage() })
      btn(tools,zoom?'Zoom 1×':'Ampliar',()=>{ zoom=!zoom; renderStage() })
      const link=add(tools,'a','Abrir imagem','hx-btn plain')
      link.href=imgUrl;link.target='_blank';link.rel='noopener noreferrer'
      tag(tools,CAT[currentAnexo.categoria]||currentAnexo.categoria)
    }

    for (const an of m.anexos) {
      btn(thumbs,(CAT[an.categoria]||an.categoria),()=>{ currentAnexo=an; rot=0; zoom=false; renderStage() },
        an===currentAnexo?'primary':'')
    }
    renderStage()

    const upWrap=add(photoPanel,'div','','hx-group')
    const catSel=add(upWrap,'select')
    for (const [k,v] of Object.entries(CAT)) catSel.add(new Option(v,k))
    const fileIn=add(upWrap,'input')
    fileIn.type='file';fileIn.accept='image/jpeg,image/png,image/webp'
    btn(upWrap,'+ Anexar foto',async ()=>{
      if (!fileIn.files?.length) { el('recError').textContent='Escolha uma foto JPEG, PNG ou WebP.'; return }
      try {
        const b64=await readFileBase64(fileIn.files[0])
        await api(ctxPath()+'/marcacoes/'+m.id+'/anexos',{
          unidade:state.unidade,categoria:catSel.value,nome:fileIn.files[0].name,
          tipo:fileIn.files[0].type,base64:b64,legibilidade:'LEGIVEL'
        })
        setNotice('Foto anexada à marcação.')
        await load(state.unidade,state.dataAgenda)
        const updated=state.marcacoes.find(x=>x.id===m.id)
        if (updated) openCompuLabSheet(updated)
      } catch (e) { el('recError').textContent=e.message }
    })

    // Ações operacionais da recepção
    const actPanel=add(left,'div','','rec-copy-section')
    add(actPanel,'h3','Ações da recepção')
    const stRow=add(actPanel,'div','','rec-tags')
    const [stLbl,stKind]=STATUS[m.status]||[m.status,'']
    tag(stRow,stLbl,stKind)
    if (m.aceiteLgpdEm) tag(stRow,'LGPD aceito em '+brWhen(m.aceiteLgpdEm),'success')
    if (m.digitandoPorNome) tag(stRow,'Em digitação: '+m.digitandoPorNome)
    if (m.registroCompulab) tag(stRow,'CompuLab #'+m.registroCompulab,'success')

    const actBtns=add(actPanel,'div','','hx-group')
    const pdfUrl='/portal/api/'+ctxPath()+'/marcacoes/'+m.id+'/pdf?unidade='+state.unidade
    const pdfLink=add(actBtns,'a','Imprimir ficha PDF','hx-btn')
    pdfLink.href=pdfUrl;pdfLink.target='_blank';pdfLink.rel='noopener noreferrer'
    btn(actBtns,'Copiar resumo completo',async ()=>{
      const linhas=[
        'Paciente: '+m.pacienteNome,
        m.cpf?'CPF: '+m.cpf:'',
        m.dataNascimento?'Nascimento: '+brDate(m.dataNascimento)+(m.sexoBiologico?' ('+m.sexoBiologico+')':''):'',
        m.nomeMae?'Mãe: '+m.nomeMae:'',
        m.cns?'CNS (SUS): '+m.cns:'',
        'Agendamento: '+brDate(m.dataAgendada)+' às '+brTime(m.horaAgendada)+(m.coletaDomiciliar?' (Coleta domiciliar)':''),
        'Modalidade: '+[modLabel,convExtra].filter(Boolean).join(' · ')+(m.carteiraNumero?' · Carteira '+m.carteiraNumero:''),
        m.medicoNome?'Médico: '+[m.medicoNome,m.medicoCrm].filter(Boolean).join(' · '):'',
        'Exames: '+(m.exames.map(e=>(e.codigo?e.codigo+' - ':'')+e.nome).join('; ') || 'Conferir na foto'),
        m.orcamentoEstimadoCentavos!=null?'Orçamento particular estimado: '+brMoney(m.orcamentoEstimadoCentavos):''
      ].filter(Boolean).join('\n')
      try {
        await navigator.clipboard.writeText(linhas)
        setNotice('Resumo completo da ficha copiado para a área de transferência.')
      } catch {
        setNotice('Não foi possível copiar automaticamente neste navegador.')
      }
    })
    if (['PENDENTE','AGUARDANDO_COMPLEMENTO'].includes(m.status)) {
      btn(actBtns,'Assumir digitação',async ()=>{
        try {
          await api(ctxPath()+'/marcacoes',{acao:'assumir_digitacao',unidade:state.unidade,id:m.id,revisao:m.revisao})
          setNotice('Marcação assumida para digitação no CompuLab.')
          await load(state.unidade,state.dataAgenda)
          const u=state.marcacoes.find(x=>x.id===m.id)
          if (u) openCompuLabSheet(u)
        } catch (e) { el('recError').textContent=e.message }
      })
    }
    if (m.status!=='CANCELADO') {
      btn(actBtns,'Editar ficha',()=>openMarcacaoForm(m))
    }
    if (m.conversaId) {
      btn(actBtns,'Abrir conversa no chat',()=>{
        closeDialog()
        selectedChat=m.conversaId
        switchTab('conversas')
      })
    }

    if (['PENDENTE','EM_DIGITACAO','AGUARDANDO_COMPLEMENTO'].includes(m.status)) {
      const launchBox=add(actPanel,'div','')
      const regLabel=add(launchBox,'label','Nº do Registro no CompuLab (opcional)','hx-field')
      const regIn=add(regLabel,'input')
      regIn.placeholder='Ex.: 206977';regIn.maxLength=40;regIn.value=m.registroCompulab||''
      const msgLabel=add(launchBox,'label','Mensagem de confirmação / preparo para o WhatsApp (opcional)','hx-field')
      const presetsComp=add(launchBox,'div','','rec-presets')
      const msgIn=add(msgLabel,'textarea')
      msgIn.value='Seu agendamento para '+brDate(m.dataAgendada)+' às '+brTime(m.horaAgendada)+' foi confirmado pela nossa recepção! Lembre-se de seguir as orientações de jejum/preparo.'
      for (const [lbl,txt] of [
        ['Confirmar coleta','Seu agendamento para '+brDate(m.dataAgendada)+' às '+brTime(m.horaAgendada)+' foi confirmado pela nossa recepção! Lembre-se de seguir as orientações de jejum/preparo e levar documento com foto.'],
        ['Foto desfocada','Olá! A foto da sua requisição médica ficou um pouco desfocada. Poderia enviar outra imagem mais nítida e bem iluminada para conferirmos os exames?'],
        ['Pedir carteirinha','Olá! Para adiantar seu cadastro no convênio, poderia enviar uma foto da frente e do verso da sua carteirinha?'],
        ['Pedir Cartão SUS','Olá! Para concluirmos sua marcação pelo SUS, poderia enviar uma foto do seu Cartão SUS (CNS) junto com a requisição médica?']
      ]) btn(presetsComp,lbl,()=>{ msgIn.value=txt },'rec-copy-btn')
      const finalBtns=add(launchBox,'div','','hx-group')
      btn(finalBtns,'Marcar como lançado no CompuLab',async ()=>{
        try {
          await api(ctxPath()+'/marcacoes',{
            acao:'lancar_compulab',unidade:state.unidade,id:m.id,revisao:m.revisao,
            registroCompulab:regIn.value.trim(),mensagemPaciente:msgIn.value.trim()
          })
          closeDialog()
          setNotice('Marcação concluída e registrada como lançada no CompuLab.')
          await load(state.unidade,state.dataAgenda)
        } catch (e) { el('recError').textContent=e.message }
      },'primary')
      btn(finalBtns,'Pedir complemento',async ()=>{
        const ped=msgIn.value.trim() || 'Olá! A foto da requisição ficou um pouco desfocada. Poderia enviar outra imagem mais nítida?'
        try {
          await api(ctxPath()+'/marcacoes',{
            acao:'pedir_complemento',unidade:state.unidade,id:m.id,revisao:m.revisao,mensagemPaciente:ped
          })
          closeDialog()
          setNotice('Solicitação de complemento registrada.')
          await load(state.unidade,state.dataAgenda)
        } catch (e) { el('recError').textContent=e.message }
      })
      btn(finalBtns,'Cancelar marcação',async ()=>{
        const motivo=prompt('Informe o motivo do cancelamento (libera a vaga da manhã):')
        if (!motivo || !motivo.trim()) return
        try {
          await api(ctxPath()+'/marcacoes',{
            acao:'cancelar',unidade:state.unidade,id:m.id,revisao:m.revisao,motivo:motivo.trim()
          })
          closeDialog()
          setNotice('Marcação cancelada e horário liberado na agenda.')
          await load(state.unidade,state.dataAgenda)
        } catch (e) { el('recError').textContent=e.message }
      },'danger')
    }

    // Coluna direita: Ficha espelhada na ordem do CompuLab com botões Copiar
    const right=add(grid,'div')

    const secId=add(right,'div','','rec-copy-section')
    add(secId,'h3','1. Ficha · Identificação do paciente (CompuLab)')
    const g1=add(secId,'div','','rec-copy-grid')
    copyField(g1,'Paciente',m.pacienteNome)
    copyField(g1,'CPF',m.cpf)
    copyField(g1,'Nascimento',brDate(m.dataNascimento))
    copyField(g1,'Sexo biológico',m.sexoBiologico || 'Não informado')
    copyField(g1,'Nome da mãe',m.nomeMae)
    if (m.nomeSocial) copyField(g1,'Nome social',m.nomeSocial)
    if (m.responsavel) copyField(g1,'Responsável (menor)',m.responsavel)
    if (m.rgNumero) copyField(g1,'Identidade (RG)',m.rgNumero+(m.rgEmissor?' · '+m.rgEmissor:''))
    if (m.modalidade==='SUS' || m.cns) {
      copyField(g1,'CNS (Cartão SUS)',m.cns)
      copyField(g1,'Raça / Etnia (BPA-I)',[m.racaCor,m.etnia].filter(Boolean).join(' · '))
    }

    const secEnd=add(right,'div','','rec-copy-section')
    add(secEnd,'h3','2. Contato, Laudo e Endereço')
    const g2=add(secEnd,'div','','rec-copy-grid')
    copyField(g2,'Celular / WhatsApp',m.celular+(m.viaWhatsapp?' (Via WhatsApp)':''))
    copyField(g2,'Enviar laudo por',m.enviarLaudoPor)
    copyField(g2,'E-mail',m.email)
    copyField(g2,'CEP',m.cep)
    const endCompleto=[m.endereco,m.numero,m.complemento,m.bairro,m.cidade,m.uf].filter(Boolean).join(', ')
    copyField(g2,'Endereço completo',endCompleto)
    if (m.codIbge) copyField(g2,'Código IBGE',m.codIbge)

    const secEx=add(right,'div','','rec-copy-section')
    add(secEx,'h3','3. Modal Exames & Carteiras')
    const g3=add(secEx,'div','','rec-copy-grid')
    copyField(g3,'Convênio / Modalidade',[modLabel,convExtra].filter(Boolean).join(' · '))
    if (m.carteiraNumero) copyField(g3,'Carteira',m.carteiraNumero+(m.carteiraValidade?' (val. '+m.carteiraValidade+')':''))
    if (m.guiaNumero || m.guiaAutorizacao) copyField(g3,'Guia / Autorização',[m.guiaNumero,m.guiaAutorizacao].filter(Boolean).join(' · '))
    copyField(g3,'Médico / CRM',[m.medicoNome,m.medicoCrm].filter(Boolean).join(' · '))
    if (m.solicitante) copyField(g3,'Solicitante',m.solicitante)
    if (m.cid) copyField(g3,'CID',m.cid)
    const listaEx=m.exames.map(e=>(e.codigo?e.codigo+' - ':'')+e.nome+(e.precoCentavos!=null?' ('+brMoney(e.precoCentavos)+')':'')).join('; ')
    copyField(g3,'Exames solicitados',listaEx)
    if (m.modalidade==='PARTICULAR' && m.orcamentoEstimadoCentavos!=null) {
      copyField(g3,'Orçamento particular estimado',brMoney(m.orcamentoEstimadoCentavos))
    }

    const tri=m.triagem || {}
    const triKeys=Object.entries(tri).filter(([,v])=>v!==null && v!=='' && v!==false)
    if (triKeys.length) {
      const secTri=add(right,'div','','rec-copy-section')
      add(secTri,'h3','4. Triagem pré-analítica (CompuLab)')
      const g4=add(secTri,'div','','rec-copy-grid')
      for (const [k,v] of triKeys) copyField(g4,k,v===true?'Sim':String(v))
    }
  }

  function readFileBase64(file) {
    return new Promise((resolve,reject)=>{
      const reader=new FileReader()
      reader.onload=()=>resolve(String(reader.result||''))
      reader.onerror=()=>reject(new Error('Não foi possível ler o arquivo.'))
      reader.readAsDataURL(file)
    })
  }

  function openMarcacaoForm(existing=null,prefillDate=null,prefillHora=null) {
    const body=openDialog(
      existing?'Editar ficha da marcação':'Nova marcação pendente',
      'Preencha os campos do CompuLab para registrar na grade da manhã.',
      false
    )
    const form=add(body,'form')
    const f=(parent,label,name,type='text',val='',req=false)=>{
      const lb=add(parent,'label',label,'hx-field')
      const inp=add(lb,type==='textarea'?'textarea':type==='select'?'select':'input')
      inp.name=name
      if (type!=='textarea' && type!=='select') inp.type=type
      if (type!=='select') inp.value=val??''
      if (req) inp.required=true
      return inp
    }

    const row1=add(form,'div','','rec-pair')
    const modSel=f(row1,'Modalidade','modalidade','select')
    for (const [k,v] of Object.entries(MOD)) modSel.add(new Option(v,k))
    modSel.value=existing?.modalidade || 'PARTICULAR'
    const convIn=f(row1,'Convênio (se aplicável)','convenioNome','text',existing?.convenioNome || '')

    const row2=add(form,'div','','rec-pair')
    const dateIn=f(row2,'Data da coleta','dataAgendada','date',existing?.dataAgendada || prefillDate || state.dataAgenda,true)
    const horaSel=f(row2,'Horário da manhã','horaAgendada','select')
    for (const s of state.agendaDia) {
      const opt=new Option(s.hora+' ('+s.livres+' livre'+(s.livres===1?'':'s')+')',s.hora)
      horaSel.add(opt)
    }
    if (existing?.horaAgendada) horaSel.value=brTime(existing.horaAgendada)
    else if (prefillHora) horaSel.value=prefillHora

    dateIn.onchange=async ()=>{
      try {
        const slots=await api(ctxPath()+'/agenda?unidade='+state.unidade+'&data='+dateIn.value)
        horaSel.replaceChildren(...slots.map(s=>new Option(s.hora+' ('+s.livres+' livres)',s.hora)))
      } catch {}
    }

    f(form,'Nome completo do paciente','pacienteNome','text',existing?.pacienteNome || '',true)
    const row3=add(form,'div','','rec-trio')
    f(row3,'CPF','cpf','text',existing?.cpf || '')
    f(row3,'Nascimento','dataNascimento','date',existing?.dataNascimento || '')
    const sexSel=f(row3,'Sexo biológico','sexoBiologico','select')
    sexSel.add(new Option('Não informado',''))
    sexSel.add(new Option('Feminino (F)','F'))
    sexSel.add(new Option('Masculino (M)','M'))
    sexSel.value=existing?.sexoBiologico || ''

    const row4=add(form,'div','','rec-pair')
    f(row4,'Nome da mãe','nomeMae','text',existing?.nomeMae || '')
    f(row4,'Celular / WhatsApp','celular','text',existing?.celular || '')

    const row5=add(form,'div','','rec-pair')
    f(row5,'CNS (Cartão SUS)','cns','text',existing?.cns || '')
    f(row5,'Raça / Cor (SUS · BPA-I)','racaCor','text',existing?.racaCor || '')

    const row6=add(form,'div','','rec-pair')
    f(row6,'Nº Carteira do convênio','carteiraNumero','text',existing?.carteiraNumero || '')
    f(row6,'Médico / CRM','medicoNome','text',existing?.medicoNome || '')

    const row7=add(form,'div','','rec-trio')
    const cepWrap=add(row7,'div','','rec-cep-row')
    const cepIn=f(cepWrap,'CEP','cep','text',existing?.cep || '')
    const endIn=f(row7,'Endereço','endereco','text',existing?.endereco || '')
    f(row7,'Número','numero','text',existing?.numero || '')
    const row7b=add(form,'div','','rec-trio')
    const baiIn=f(row7b,'Bairro','bairro','text',existing?.bairro || '')
    const cidIn=f(row7b,'Cidade','cidade','text',existing?.cidade || '')
    const ufIn=f(row7b,'UF','uf','text',existing?.uf || '')
    btn(cepWrap,'Buscar CEP',async ()=>{
      const dig=cepIn.value.replace(/\D/g,'')
      if (dig.length!==8) { el('recError').textContent='Informe um CEP com 8 dígitos.'; return }
      el('recError').textContent=''
      try {
        const res=await api(ctxPath()+'/cep?unidade='+state.unidade+'&cep='+dig)
        if (res.cep) cepIn.value=res.cep
        if (res.endereco) endIn.value=res.endereco
        if (res.bairro) baiIn.value=res.bairro
        if (res.cidade) cidIn.value=res.cidade
        if (res.uf) ufIn.value=res.uf
      } catch (err) { el('recError').textContent=err.message }
    })

    f(form,'Exames solicitados (separados por vírgula ou ponto e vírgula)','examesTexto','textarea',
      (existing?.exames||[]).map(e=>e.nome).join('; '))
    f(form,'Medicamentos / preparo / observações clínicas','medicamento','text',existing?.triagem?.medicamento || '')

    const checks=add(form,'div','','rec-check-grid')
    const mkChk=(name,label,val)=>{
      const lb=add(checks,'label')
      const inp=add(lb,'input');inp.type='checkbox';inp.name=name;inp.checked=Boolean(val)
      lb.append(document.createTextNode(label))
    }
    mkChk('coletaDomiciliar','Coleta domiciliar (CDom)',existing?.coletaDomiciliar)
    mkChk('urgente','Urgente',existing?.urgente)
    mkChk('aceiteLgpd','Paciente confirmou ciência LGPD',existing?.aceiteLgpdEm || !existing)

    let photoInput=null
    if (!existing) {
      const lb=add(form,'label','Foto da requisição médica (opcional · JPEG/PNG/WebP até 3 MB)','hx-field')
      photoInput=add(lb,'input');photoInput.type='file';photoInput.accept='image/jpeg,image/png,image/webp'
    }

    const actions=add(form,'div','','hx-actions')
    btn(actions,'Cancelar',closeDialog)
    const save=add(actions,'button',existing?'Salvar alterações':'Registrar marcação','hx-btn primary')
    save.type='submit'

    form.onsubmit=async e=>{
      e.preventDefault()
      el('recError').textContent=''
      const fd=new FormData(form)
      const exames=(String(fd.get('examesTexto')||'')).split(/[;,\n]/).map(s=>s.trim()).filter(Boolean)
        .map(nome=>({nome,codigo:'',precoCentavos:null,confiancaIa:'MANUAL',preparo:''}))
      const anexos=[]
      if (photoInput?.files?.length) {
        const b64=await readFileBase64(photoInput.files[0])
        anexos.push({categoria:'REQUISICAO',nome:photoInput.files[0].name,tipo:photoInput.files[0].type,base64:b64,legibilidade:'LEGIVEL'})
      }
      const payload={
        acao:existing?'editar':'criar',
        envio:existing?null:crypto.randomUUID(),
        unidade:state.unidade,
        id:existing?.id || null,
        revisao:existing?.revisao || null,
        modalidade:fd.get('modalidade'),
        convenioNome:fd.get('convenioNome'),
        carteiraNumero:fd.get('carteiraNumero'),
        dataAgendada:fd.get('dataAgendada'),
        horaAgendada:fd.get('horaAgendada'),
        coletaDomiciliar:fd.has('coletaDomiciliar'),
        urgente:fd.has('urgente'),
        pacienteNome:fd.get('pacienteNome'),
        cpf:fd.get('cpf'),
        dataNascimento:fd.get('dataNascimento') || null,
        sexoBiologico:fd.get('sexoBiologico'),
        nomeMae:fd.get('nomeMae'),
        cns:fd.get('cns'),
        racaCor:fd.get('racaCor'),
        celular:fd.get('celular'),
        viaWhatsapp:true,
        cep:fd.get('cep'),
        endereco:fd.get('endereco'),
        numero:fd.get('numero'),
        bairro:fd.get('bairro'),
        cidade:fd.get('cidade'),
        uf:fd.get('uf'),
        medicoNome:fd.get('medicoNome'),
        exames,
        triagem:fd.get('medicamento')?{medicamento:fd.get('medicamento')}:{},
        aceiteLgpd:fd.has('aceiteLgpd'),
        anexos
      }
      try {
        await api(ctxPath()+'/marcacoes',payload)
        closeDialog()
        setNotice(existing?'Ficha da marcação atualizada.':'Marcação registrada na fila pendente.')
        await load(state.unidade,payload.dataAgendada)
      } catch (err) {
        el('recError').textContent=err.message
      }
    }
  }

  function renderConversas() {
    const list=el('recChatList')
    list.replaceChildren()
    const filterBar=add(list,'div','','rec-chat-filters')
    for (const [code,lbl] of [
      ['','Todas ('+state.conversas.length+')'],
      ['AGUARDANDO_HUMANO','Aguardando humano'],
      ['HUMANO_ATIVO','Humano'],
      ['IA_ATIVA','IA ativa'],
      ['COM_MARCACAO','Com pré-marcação']
    ]) {
      const fb=btn(filterBar,lbl,()=>{ chatFilter=code; renderConversas() },'rec-copy-btn '+(chatFilter===code?'primary':''))
      fb.setAttribute('aria-pressed',String(chatFilter===code))
    }
    const filtered=state.conversas.filter(cv=>{
      if (chatFilter==='COM_MARCACAO') return Boolean(cv.marcacaoId)
      if (chatFilter) return cv.modo===chatFilter
      return true
    })
    if (!filtered.length) {
      add(list,'p',state.conversas.length?'Nenhuma conversa neste filtro.':'Nenhuma conversa ainda. Use "Simular paciente WhatsApp" para testar o fluxo.')
      el('recChatThread').replaceChildren(add(document.createElement('p'),'p','Selecione ou simule uma conversa para começar.'))
      return
    }
    if (!selectedChat || !filtered.some(c=>c.id===selectedChat)) {
      selectedChat=filtered[0].id
    }
    for (const cv of filtered) {
      const b=add(list,'button','','rec-chat-item')
      b.type='button'
      b.setAttribute('aria-current',String(cv.id===selectedChat))
      if (cv.modo==='AGUARDANDO_HUMANO') b.dataset.urgent='true'
      const top=add(b,'div','','split')
      add(top,'strong',cv.contatoNome || cv.telefone)
      const [mLabel,mState]=MODOS_CHAT[cv.modo]||[cv.modo,'']
      tag(top,mLabel,mState)
      add(b,'small',cv.telefone+(cv.naoLidas?' · '+cv.naoLidas+' nova(s)':'')+(cv.marcacaoId?' · Ficha criada':''))
      add(b,'small',cv.ultimaPrevia || 'Sem mensagens')
      b.onclick=()=>{ selectedChat=cv.id; renderConversas() }
    }
    loadChatThread(filtered.find(c=>c.id===selectedChat))
  }

  async function loadChatThread(cv) {
    const host=el('recChatThread')
    host.replaceChildren()
    if (!cv) return
    const head=add(host,'div','','split')
    const info=add(head,'div')
    add(info,'strong',(cv.contatoNome || cv.telefone)+' · '+cv.telefone)
    const [mLabel,mState]=MODOS_CHAT[cv.modo]||[cv.modo,'']
    const meta=add(info,'div','','rec-tags')
    tag(meta,mLabel,mState)
    tag(meta,cv.canal==='WHATSAPP'?'WhatsApp Coexistence':'Simulador de ensaio')
    if (cv.pausadaAte && cv.modo==='HUMANO_ATIVO') tag(meta,'IA pausada até '+brWhen(cv.pausadaAte))
    if (cv.motivoTransferencia) tag(meta,'Motivo: '+cv.motivoTransferencia,'warning')

    const ctrls=add(head,'div','','hx-group')
    if (cv.marcacaoId) {
      btn(ctrls,'Abrir ficha no CompuLab →',()=>{
        const m=state.marcacoes.find(x=>x.id===cv.marcacaoId)
        if (m) openCompuLabSheet(m)
        else switchTab('marcacoes')
      },'primary')
    }
    if (cv.modo!=='HUMANO_ATIVO') {
      btn(ctrls,'Assumir conversa',async ()=>{
        await api(ctxPath()+'/conversas',{acao:'assumir',unidade:state.unidade,id:cv.id,revisao:cv.revisao})
        setNotice('Conversa assumida pela recepção. IA pausada.')
        await load(state.unidade,state.dataAgenda)
      },cv.marcacaoId?'':'primary')
    }
    if (cv.modo!=='IA_ATIVA') {
      btn(ctrls,'Devolver para IA',async ()=>{
        await api(ctxPath()+'/conversas',{acao:'devolver_ia',unidade:state.unidade,id:cv.id,revisao:cv.revisao})
        setNotice('Conversa devolvida para a assistente IA.')
        await load(state.unidade,state.dataAgenda)
      })
    }
    btn(ctrls,'Simular resposta no celular',async ()=>{
      await api(ctxPath()+'/conversas',{acao:'simular_celular',unidade:state.unidade,id:cv.id,
        conteudo:'Oi! Sou da recepção falando pelo celular do laboratório, já vou verificar sua guia.'})
      setNotice('Eco do celular registrado (Coexistence): IA pausada automaticamente.')
      await load(state.unidade,state.dataAgenda)
    })

    const rascEntries=Object.entries(cv.rascunho || {}).filter(([,v])=>v!=null && v!=='' && !(Array.isArray(v) && !v.length))
    if (rascEntries.length || cv.totalAnexosRascunho) {
      const det=add(host,'details','','rec-draft-box')
      add(det,'summary','Rascunho estruturado da IA · '+rascEntries.length+' campo(s)'+(cv.totalAnexosRascunho?' · '+cv.totalAnexosRascunho+' foto(s)':''))
      const dg=add(det,'div','','rec-draft-grid')
      for (const [k,v] of rascEntries) {
        const cell=add(dg,'div')
        add(cell,'small',k)
        const txtVal=Array.isArray(v)?v.map(x=>x?.nome||String(x)).join(', '):typeof v==='object'?JSON.stringify(v):String(v)
        add(cell,'strong',txtVal)
      }
    }

    const box=add(host,'div','','rec-messages')
    add(box,'p','Carregando mensagens…')
    try {
      const msgs=await api(ctxPath()+'/conversas/'+cv.id+'/mensagens?unidade='+state.unidade)
      box.replaceChildren()
      for (const m of msgs) {
        const bubble=add(box,'article','','rec-msg')
        bubble.dataset.dir=m.direcao
        bubble.dataset.origem=m.origem
        const h=add(bubble,'div','','rec-msg-head')
        add(h,'strong',(ORIGEM[m.origem]||m.origem)+(m.autorNome?' · '+m.autorNome:''))
        add(h,'span',brWhen(m.instante))
        add(bubble,'div',m.conteudo)
      }
      box.scrollTop=box.scrollHeight
    } catch (e) {
      box.replaceChildren(add(document.createElement('p'),'p',e.message))
    }

    const form=add(host,'form','','rec-chat-compose')
    const txt=add(form,'textarea')
    txt.placeholder='Escreva uma resposta humana pelo painel (pausa a IA automaticamente)…'
    txt.maxLength=2000
    const rowBtns=add(form,'div','','hx-group')
    const send=add(rowBtns,'button','Enviar resposta humana','hx-btn primary')
    send.type='submit'
    const simFile=add(rowBtns,'input')
    simFile.type='file';simFile.accept='image/jpeg,image/png,image/webp'
    simFile.title='Foto opcional para simular envio do paciente'
    btn(rowBtns,'Simular nova mensagem do paciente',async ()=>{
      if (!txt.value.trim() && !simFile.files?.length) { setNotice('Digite no campo acima ou escolha uma foto fictícia do paciente.'); return }
      let anexo=null
      if (simFile.files?.length) {
        const b64=await readFileBase64(simFile.files[0])
        anexo={categoria:'REQUISICAO',nome:simFile.files[0].name,tipo:simFile.files[0].type,base64:b64,legibilidade:'NAO_AVALIADA'}
      }
      const resp=await api(ctxPath()+'/conversas',{acao:'simular_paciente',unidade:state.unidade,id:cv.id,conteudo:txt.value.trim(),anexo})
      txt.value='';simFile.value=''
      if (resp.modo==='AGUARDANDO_HUMANO') notify('Atendimento transferido','Paciente aguardando resposta da recepção.')
      if (resp.marcacaoId) setNotice('Pré-marcação criada automaticamente pela Hexxon Intelligence!')
      await load(state.unidade,state.dataAgenda)
    })
    form.onsubmit=async e=>{
      e.preventDefault()
      if (!txt.value.trim()) return
      await api(ctxPath()+'/conversas',{acao:'enviar_humano',unidade:state.unidade,id:cv.id,conteudo:txt.value.trim()})
      txt.value=''
      setNotice('Resposta enviada. IA pausada nesta conversa.')
      await load(state.unidade,state.dataAgenda)
    }
  }

  function openSimuladorDialog() {
    const body=openDialog('Simular mensagem de paciente (WhatsApp)','Teste as regras reais: Unimed bloqueada, orçamento particular, SUS, bioresultados.com.br ou transferência para humano.')
    const form=add(body,'form')
    const r1=add(form,'div','','rec-pair')
    const nIn=add(add(r1,'label','Nome fictício','hx-field'),'input');nIn.name='nome';nIn.value='Paciente Teste';nIn.required=true
    const tIn=add(add(r1,'label','Telefone WhatsApp','hx-field'),'input');tIn.name='tel';tIn.value='(51) 99999-0101';tIn.required=true
    const mIn=add(add(form,'label','Mensagem do paciente','hx-field'),'textarea');mIn.name='msg'
    mIn.placeholder='Ex.: "Aceita Unimed?", "Quanto custa glicose e hemograma?", "Quero marcar pelo SUS", "Meu resultado já saiu?", "Quero falar com atendente"'
    const fIn=add(add(form,'label','Foto da requisição / carteirinha / Cartão SUS (opcional · JPEG/PNG/WebP)','hx-field'),'input')
    fIn.type='file';fIn.accept='image/jpeg,image/png,image/webp'
    const presets=add(form,'div','','hx-group')
    for (const [lbl,sample] of [
      ['Testar Unimed','Olá, vocês aceitam Unimed para exame de sangue?'],
      ['Testar orçamento','Quanto custa glicose e hemograma no particular?'],
      ['Testar SUS','Quero marcar exames pelo SUS para amanhã de manhã'],
      ['Testar resultado','Meu resultado já está pronto?'],
      ['Pré-marcar completo','Quero agendar particular glicose e hemograma amanhã às 08:30, CPF 123.456.789-00, CEP 96015-000. Aceito LGPD, pode confirmar agendamento!'],
      ['Pedir humano','Quero falar com uma atendente da recepção']
    ]) btn(presets,lbl,()=>{ mIn.value=sample })
    const acts=add(form,'div','','hx-actions')
    btn(acts,'Fechar',closeDialog)
    const go=add(acts,'button','Enviar mensagem simulada','hx-btn primary');go.type='submit'
    form.onsubmit=async e=>{
      e.preventDefault()
      try {
        let anexo=null
        if (fIn.files?.length) {
          const b64=await readFileBase64(fIn.files[0])
          anexo={categoria:'REQUISICAO',nome:fIn.files[0].name,tipo:fIn.files[0].type,base64:b64,legibilidade:'NAO_AVALIADA'}
        }
        const resp=await api(ctxPath()+'/conversas',{
          acao:'simular_paciente',unidade:state.unidade,
          telefone:tIn.value.trim(),contatoNome:nIn.value.trim(),conteudo:mIn.value.trim(),anexo
        })
        closeDialog()
        selectedChat=resp.id
        if (resp.modo==='AGUARDANDO_HUMANO') notify('Conversa transferida','Nova conversa aguardando a recepção.')
        setNotice(resp.marcacaoId?'Pré-marcação criada automaticamente pela IA na fila do CompuLab!':(resp.respostaIa?'Assistente IA respondeu no simulador.':'Mensagem registrada.'))
        await load(state.unidade,state.dataAgenda)
        switchTab('conversas')
      } catch (err) { el('recError').textContent=err.message }
    }
  }

  function renderAgenda() {
    const grid=el('recAgendaSlots')
    grid.replaceChildren()
    let exportBtn=el('recAgendaCsvLink')
    if (!exportBtn) {
      const head=el('recPanel_agenda').querySelector('.split')
      exportBtn=add(head,'a','Exportar agenda CSV','hx-btn')
      exportBtn.id='recAgendaCsvLink'
    }
    exportBtn.href='/portal/api/'+ctxPath()+'/agenda/csv?unidade='+state.unidade+'&data='+state.dataAgenda
    for (const s of state.agendaDia) {
      const card=add(grid,'div','','rec-slot')
      if (s.livres===0) card.dataset.full='true'
      add(card,'strong',s.hora)
      tag(card,s.livres>0?(s.livres+' de '+s.vagasTotal+' livres'):'Lotado',s.livres===0?'error':s.livres===1?'warning':'success')
      if (s.livres>0) {
        btn(card,'+ Agendar '+s.hora,()=>openMarcacaoForm(null,state.dataAgenda,s.hora))
      }
    }
  }

  function renderPrecos() {
    const host=el('recPrecosList')
    host.replaceChildren()
    el('recNewPreco').hidden=!state.podeConfigurar
    el('recImportCsv').hidden=!state.podeConfigurar
    let csvLink=el('recPrecosCsvLink')
    if (!csvLink) {
      const tools=el('recNewPreco').parentElement
      csvLink=add(tools,'a','Baixar CSV / Modelo','hx-btn')
      csvLink.id='recPrecosCsvLink'
      tools.prepend(csvLink)
    }
    csvLink.href='/portal/api/'+ctxPath()+'/precos/csv?unidade='+state.unidade
    const q=(el('recPrecoSearch').value||'').trim().toLowerCase()
    const items=state.precos.filter(p=>!q || [p.codigo,p.nome,p.sinonimos].join(' ').toLowerCase().includes(q))
    if (!items.length) { add(host,'p','Nenhum exame cadastrado na tabela particular desta unidade.'); return }
    const tbl=add(host,'table','','hx-table')
    const thead=add(tbl,'thead')
    const hr=add(thead,'tr')
    for (const h of ['Código','Exame e sinônimos','Jejum / preparo','Preço','Situação','Ações']) add(hr,'th',h)
    const tb=add(tbl,'tbody')
    for (const p of items) {
      const tr=add(tb,'tr')
      add(tr,'td',p.codigo || '—')
      const tdN=add(tr,'td')
      add(tdN,'strong',p.nome)
      if (p.sinonimos) add(tdN,'small',' · '+p.sinonimos)
      add(tr,'td',[p.jejumHoras!=null?p.jejumHoras+'h jejum':'',p.preparo].filter(Boolean).join(' · ') || 'Sem preparo')
      add(tr,'td',brMoney(p.precoCentavos))
      const tdS=add(tr,'td');tag(tdS,p.ativo?'Ativo':'Inativo',p.ativo?'success':'')
      const tdA=add(tr,'td')
      if (state.podeConfigurar) {
        btn(tdA,'Editar',()=>openPrecoForm(p),'plain')
        btn(tdA,p.ativo?'Inativar':'Reativar',async ()=>{
          await api(ctxPath()+'/precos',{acao:p.ativo?'inativar':'reativar',unidade:state.unidade,id:p.id,revisao:p.revisao})
          setNotice(p.ativo?'Exame inativado.':'Exame reativado.')
          await load(state.unidade,state.dataAgenda)
        },'plain')
      }
    }
  }

  function openPrecoForm(existing=null) {
    const body=openDialog(existing?'Editar exame particular':'Novo exame particular','Usado pela IA para calcular estimativas de orçamento e informar preparo.')
    const form=add(body,'form')
    const r1=add(form,'div','','rec-pair')
    const cIn=add(add(r1,'label','Código CompuLab','hx-field'),'input');cIn.value=existing?.codigo || ''
    const nIn=add(add(r1,'label','Nome do exame','hx-field'),'input');nIn.value=existing?.nome || '';nIn.required=true
    const sIn=add(add(form,'label','Sinônimos (separados por vírgula)','hx-field'),'input');sIn.value=existing?.sinonimos || ''
    const r2=add(form,'div','','rec-pair')
    const pIn=add(add(r2,'label','Preço particular (R$)','hx-field'),'input');pIn.type='number';pIn.step='0.01';pIn.min='0';pIn.required=true
    pIn.value=existing?(existing.precoCentavos/100).toFixed(2):''
    const jIn=add(add(r2,'label','Jejum (horas)','hx-field'),'input');jIn.type='number';jIn.min='0';jIn.max='48'
    jIn.value=existing?.jejumHoras ?? ''
    const prIn=add(add(form,'label','Instruções de preparo','hx-field'),'textarea');prIn.value=existing?.preparo || ''
    const acts=add(form,'div','','hx-actions')
    btn(acts,'Cancelar',closeDialog)
    const sv=add(acts,'button','Salvar','hx-btn primary');sv.type='submit'
    form.onsubmit=async e=>{
      e.preventDefault()
      try {
        await api(ctxPath()+'/precos',{
          acao:existing?'editar':'criar',envio:existing?null:crypto.randomUUID(),
          unidade:state.unidade,id:existing?.id || null,revisao:existing?.revisao || null,
          codigo:cIn.value.trim(),nome:nIn.value.trim(),sinonimos:sIn.value.trim(),
          precoCentavos:Math.round(Number(pIn.value)*100),
          jejumHoras:jIn.value===''?null:Number(jIn.value),preparo:prIn.value.trim()
        })
        closeDialog()
        setNotice(existing?'Exame atualizado.':'Exame adicionado à tabela particular.')
        await load(state.unidade,state.dataAgenda)
      } catch (err) { el('recError').textContent=err.message }
    }
  }

  function openImportCsvDialog() {
    const body=openDialog('Importar tabela particular (CSV)','Formato: codigo;nome;sinonimos;preco;jejum_horas;preparo (até 500 linhas).')
    const form=add(body,'form')
    const ta=add(add(form,'label','Conteúdo CSV','hx-field'),'textarea')
    ta.rows=8
    ta.value='codigo;nome;sinonimos;preco;jejum_horas;preparo\nGLIC;Glicose;glicemia,acucar;18,50;8;Jejum de 8h, água liberada\nHEMO;Hemograma Completo;hemograma,sangue;28,00;0;Não exige jejum obrigatório'
    const acts=add(form,'div','','hx-actions')
    btn(acts,'Cancelar',closeDialog)
    const sv=add(acts,'button','Importar tabela','hx-btn primary');sv.type='submit'
    form.onsubmit=async e=>{
      e.preventDefault()
      try {
        const res=await api(ctxPath()+'/precos',{acao:'importar_csv',unidade:state.unidade,csv:ta.value})
        closeDialog()
        setNotice(res.importados+' exame(s) importado(s) na tabela particular.')
        await load(state.unidade,state.dataAgenda)
      } catch (err) { el('recError').textContent=err.message }
    }
  }

  function renderConfig() {
    const integBox=el('recIntegStatus')
    if (integBox) {
      integBox.replaceChildren()
      const it=state.integracao || {}
      const tags=add(integBox,'div','','rec-tags')
      tag(tags,it.openaiConfigurada?'OpenAI API ativa no servidor':'OpenAI API aguardando credencial no Hexxon App',it.openaiConfigurada?'success':'warning')
      tag(tags,it.whatsappTokenConfigurado?'Meta Cloud API token ativo':'Meta Cloud API token pendente',it.whatsappTokenConfigurado?'success':'warning')
      tag(tags,it.whatsappAppSecretConfigurado && it.whatsappVerifyTokenConfigurado?'Webhook HMAC-SHA256 protegido':'Webhook aguardando segredos no servidor',
        it.whatsappAppSecretConfigurado && it.whatsappVerifyTokenConfigurado?'success':'warning')
      const hookUrl=location.origin+(it.webhookCaminho || '/webhooks/whatsapp')
      const hookRow=add(integBox,'div','','hx-group')
      add(hookRow,'small','URL do Webhook Meta:')
      add(hookRow,'code',hookUrl)
      btn(hookRow,'Copiar URL',async ()=>{
        try { await navigator.clipboard.writeText(hookUrl); setNotice('URL do Webhook copiada.') } catch {}
      },'rec-copy-btn')
    }
    const form=el('recConfigForm')
    const c=state.config
    form.iaAtiva.checked=c.iaAtiva
    form.modoWhatsapp.value=c.modoWhatsapp
    form.whatsappVerificado.checked=Boolean(c.whatsappVerificado)
    form.whatsappPhoneNumberId.value=c.whatsappPhoneNumberId || ''
    form.whatsappWabaId.value=c.whatsappWabaId || ''
    form.whatsappNumeroExibicao.value=c.whatsappNumeroExibicao || ''
    form.expedienteInicio.value=brTime(c.expedienteInicio)
    form.expedienteFim.value=brTime(c.expedienteFim)
    form.agendaInicio.value=brTime(c.agendaInicio)
    form.agendaFim.value=brTime(c.agendaFim)
    form.intervaloMinutos.value=String(c.intervaloMinutos)
    form.vagasPorHorario.value=String(c.vagasPorHorario)
    form.coletaDomiciliarAtiva.checked=c.coletaDomiciliarAtiva
    form.pausaIaHoras.value=String(c.pausaIaHoras)
    form.portalResultadosUrl.value=c.portalResultadosUrl || ''
    form.conveniosAceitos.value=c.conveniosAceitos || ''
    form.conveniosBloqueados.value=c.conveniosBloqueados || ''
    form.mensagemBloqueioConvenio.value=c.mensagemBloqueioConvenio || ''
    form.mensagemBoasVindas.value=c.mensagemBoasVindas || ''
    const disabled=!state.podeConfigurar
    for (const ctrl of form.elements) ctrl.disabled=disabled
    el('recConfigSave').hidden=disabled
  }

  function initEvents() {
    el('recUnit').onchange=()=>load(el('recUnit').value,el('recAgendaDate').value).catch(fail)
    el('recReload').onclick=()=>load(state?.unidade,el('recAgendaDate').value).catch(fail)
    el('recNewMarcacao').onclick=()=>openMarcacaoForm()
    el('recSimulateBtn').onclick=()=>openSimuladorDialog()
    el('recSoundToggle').onclick=async ()=>{
      soundOn=!soundOn
      if (soundOn && 'Notification' in window && Notification.permission==='default') {
        try { await Notification.requestPermission() } catch {}
      }
      el('recSoundToggle').setAttribute('aria-pressed',String(soundOn))
      el('recSoundToggle').textContent=soundOn?'Alertas sonoros: ligados':'Ativar alertas sonoros'
      if (soundOn) beep()
    }
    el('recSearch').oninput=()=>state && renderMarcacoes()
    el('recFilterStatus').onchange=()=>state && renderMarcacoes()
    el('recFilterMod').onchange=()=>state && renderMarcacoes()
    el('recAgendaDate').onchange=()=>load(state.unidade,el('recAgendaDate').value).catch(fail)
    el('recPrecoSearch').oninput=()=>state && renderPrecos()
    el('recNewPreco').onclick=()=>openPrecoForm()
    el('recImportCsv').onclick=()=>openImportCsvDialog()
    el('recDialogClose').onclick=closeDialog
    for (const b of document.querySelectorAll('#recTabs [data-rec-tab]')) {
      b.onclick=()=>switchTab(b.dataset.recTab)
    }
    el('recConfigForm').onsubmit=async e=>{
      e.preventDefault()
      const f=e.target
      try {
        await api(ctxPath()+'/config',{
          unidade:state.unidade,revisao:state.config.revisao,
          iaAtiva:f.iaAtiva.checked,modoWhatsapp:f.modoWhatsapp.value,
          whatsappVerificado:f.whatsappVerificado.checked,
          whatsappPhoneNumberId:f.whatsappPhoneNumberId.value.trim(),
          whatsappWabaId:f.whatsappWabaId.value.trim(),
          whatsappNumeroExibicao:f.whatsappNumeroExibicao.value.trim(),
          expedienteInicio:f.expedienteInicio.value,expedienteFim:f.expedienteFim.value,
          diasExpediente:'1,2,3,4,5,6',
          agendaInicio:f.agendaInicio.value,agendaFim:f.agendaFim.value,
          intervaloMinutos:Number(f.intervaloMinutos.value),vagasPorHorario:Number(f.vagasPorHorario.value),
          coletaDomiciliarAtiva:f.coletaDomiciliarAtiva.checked,pausaIaHoras:Number(f.pausaIaHoras.value),
          portalResultadosUrl:f.portalResultadosUrl.value.trim(),
          conveniosAceitos:f.conveniosAceitos.value.trim(),
          conveniosBloqueados:f.conveniosBloqueados.value.trim(),
          mensagemBloqueioConvenio:f.mensagemBloqueioConvenio.value.trim(),
          mensagemBoasVindas:f.mensagemBoasVindas.value.trim()
        })
        setNotice('Configuração da recepção e WhatsApp salva.')
        await load(state.unidade,state.dataAgenda)
      } catch (err) { setNotice(err.message) }
    }
  }

  let wired=false
  async function open(options={}) {
    if (!wired) { initEvents(); wired=true }
    el('recWork').hidden=false
    if (options?.tab) switchTab(options.tab)
    else switchTab(tab)
    await load(options?.unidade || state?.unidade,null)
    if (pollTimer) clearInterval(pollTimer)
    pollTimer=setInterval(()=>{
      if (!el('recWork').hidden && state?.unidade) load(state.unidade,state.dataAgenda,true).catch(()=>{})
    },15000)
  }

  return {open,reset}
})()

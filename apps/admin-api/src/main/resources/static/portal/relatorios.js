'use strict'

// Central de Relatórios V2 multiempresa · Hexxon Labs.
const relatorios=(()=>{
  const etiquetas=['Sem etiqueta','Rascunho','Revisão interna','Mensal','Auditoria']
  const el=id=>document.getElementById(id)
  const fmtDate=d=>d?d.split('-').reverse().join('/'):'—'
  const fmtTime=t=>t?new Date(t).toLocaleString('pt-BR'):'—'
  const apiBase=()=>labsPath()+'relatorios/'
  const unitName=()=>el('repUnit').selectedOptions[0]?.text || ''
  let session=null
  let tab='catalogo'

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
    const input=appendText(wrap,type==='select'?'select':'input','')
    input.name=name
    input.required=required
    if (type==='select') {
      for (const opt of extra.options||[]) {
        if (Array.isArray(opt)) input.add(new Option(opt[1],opt[0]))
        else input.add(new Option(opt,opt))
      }
    } else {
      input.type=type
      if (extra.max) input.maxLength=extra.max
      if (extra.placeholder) input.placeholder=extra.placeholder
      if (extra.list) input.setAttribute('list',extra.list)
      if (type==='password') input.autocomplete='current-password'
    }
    if (type!=='file') input.value=value??''
    return input
  }

  function reset() {
    session=null
    tab='catalogo'
    const dialog=el('repDialog')
    if (dialog?.open) dialog.close()
    const work=el('repWork')
    if (!work) return
    work.hidden=true
    for (const id of ['repUnit','repCatalog','repList','repFields','repNotice','repError','repContext','repVerifyResult'])
      el(id)?.replaceChildren()
    if (el('repVerifyHash')) el('repVerifyHash').value=''
    if (el('repSearch')) el('repSearch').value=''
    if (el('repFilterModel')) el('repFilterModel').value=''
    if (el('repFilterState')) el('repFilterState').value=''
    if (el('repFilterTag')) el('repFilterTag').value=''
  }

  function setTab(next) {
    tab=next
    for (const b of document.querySelectorAll('#repTabs button'))
      b.setAttribute('aria-pressed',String(b.dataset.repTab===next))
    el('repCatalogPanel').hidden=next!=='catalogo'
    el('repArchivePanel').hidden=next!=='acervo'
    el('repVerifyPanel').hidden=next!=='verificar'
  }

  async function open() {
    el('repWork').hidden=false
    setTab('catalogo')
    await load(null,'')
  }

  async function load(unit,notice='') {
    const state={unit:unit||el('repUnit').value||null,modelos:[],documentos:[],equipamentos:[],task:null}
    session=state
    el('repNotice').textContent='Carregando…'
    try {
      const qs=state.unit?'?unidade='+state.unit:''
      const [data,sug]=await Promise.all([
        api(apiBase()+'painel'+qs),
        api(apiBase()+'sugestoes-equipamentos'+qs).catch(()=>({equipamentos:[]}))
      ])
      if (state!==session) return
      Object.assign(state,data,{equipamentos:sug?.equipamentos||[]})
      const sel=el('repUnit')
      sel.replaceChildren(...data.unidades.map(u=>new Option(u.nome,u.id)))
      sel.value=data.unidade
      sel.parentElement.hidden=data.unidades.length===1
      const fm=el('repFilterModel')
      if (fm) {
        const prev=fm.value
        fm.replaceChildren(new Option('Todos',''),...data.modelos.map(m=>new Option(m.titulo,m.codigo)))
        fm.value=data.modelos.some(m=>m.codigo===prev)?prev:''
      }
      renderCatalog(state)
      renderArchive(state)
      el('repNotice').textContent=notice
    } catch (err) {
      if (state===session) nativeFailure(err,el('repNotice'))
    }
  }

  function renderCatalog(state) {
    const host=el('repCatalog')
    host.replaceChildren()
    for (const m of state.modelos) {
      const card=appendText(host,'article','')
      card.className='rep-card'
      const top=appendText(card,'div','')
      const tag=appendText(top,'span',m.categoria)
      tag.className='hx-tag'
      appendText(top,'h3',m.titulo)
      appendText(top,'p',m.descricao)
      const actions=appendText(card,'div','')
      actions.className='hx-group'
      btn(actions,'Emitir relatório',()=>openDrawer(state,'emitir',m),'primary')
      btn(actions,'Prévia',()=>openDrawer(state,'previa',m))
    }
  }

  function renderArchive(state) {
    const host=el('repList')
    host.replaceChildren()
    const query=normalized(el('repSearch').value.trim())
    const fModel=el('repFilterModel')?.value || ''
    const fState=el('repFilterState').value
    const fTag=el('repFilterTag').value
    const rows=state.documentos.filter(d=>
      (!fModel || d.modelo===fModel) &&
      (!fState || d.estado===fState) &&
      (!fTag || d.etiqueta===fTag) &&
      normalized([d.titulo,d.etiqueta,d.estado,d.autor,d.resumo].join(' ')).includes(query)
    )
    el('repCount').textContent=rows.length+' de '+state.documentos.length+(state.documentos.length===1?' emissão':' emissões')
    if (!rows.length) {
      appendText(host,'p',state.documentos.length?'Nenhum relatório corresponde aos filtros.':'Nenhum relatório arquivado nesta unidade ainda.')
      return
    }
    for (const d of rows) {
      const row=appendText(host,'article','')
      row.className='rep-row'
      const info=appendText(row,'div','')
      appendText(info,'strong',d.titulo)
      appendText(info,'small',fmtDate(d.inicio)+' a '+fmtDate(d.fim)+' · Emitido por '+d.autor+' em '+fmtTime(d.criadoEm))
      const hash=appendText(info,'small','SHA-256 '+d.resumo.slice(0,24)+'…')
      hash.className='rep-hash'

      const st=appendText(row,'div','')
      const tag=appendText(st,'span',d.estado)
      tag.className='hx-tag'
      tag.dataset.state=d.estado==='Assinado'?'success':d.estado==='Cancelado'?'error':'warning'
      appendText(st,'small',d.etiqueta)

      const actions=appendText(row,'div','')
      actions.className='hx-group'
      btn(actions,'Baixar PDF',()=>download(state,'arquivo',d.id,'relatorio-'+d.modelo+'.pdf'),'plain')
      btn(actions,'Comprovante',()=>download(state,'comprovante',d.id,'comprovante-'+d.id.slice(0,8)+'.pdf'),'plain')
      btn(actions,'Detalhes',()=>openDrawer(state,'detalhes',d),'plain')
      if (d.estado==='Pendente' && state.podeAssinar)
        btn(actions,'Assinar',()=>openDrawer(state,'assinar',d),'primary')
    }
  }

  async function download(state,endpoint,id,filename) {
    try {
      const blob=await api(apiBase()+endpoint+'?unidade='+state.unidade+'&id='+id,undefined,true)
      const link=document.createElement('a')
      link.href=URL.createObjectURL(blob)
      link.download=filename
      link.click()
      setTimeout(()=>URL.revokeObjectURL(link.href),30000)
    } catch (err) {
      if (state===session) nativeFailure(err,el('repNotice'))
    }
  }

  function openDrawer(state,mode,item) {
    if (state!==session) return
    const dialog=el('repDialog')
    const fields=el('repFields')
    fields.replaceChildren()
    el('repError').textContent=''
    const submit=el('repCommit')
    submit.disabled=false
    submit.hidden=mode==='detalhes'
    submit.classList.toggle('danger',mode==='cancelar')
    submit.classList.toggle('primary',mode!=='cancelar')
    const titles={emitir:'Emitir relatório oficial',previa:'Prévia do relatório',
      detalhes:'Detalhes e trilha do relatório',assinar:'Assinar relatório',
      classificar:'Alterar etiqueta',cancelar:'Cancelar relatório pendente'}
    el('repHeading').textContent=titles[mode]
    el('repContext').textContent=[unitName(),item?.titulo].filter(Boolean).join(' · ')
    submit.textContent=mode==='previa'?'Gerar prévia PDF':mode==='emitir'?'Arquivar e emitir PDF'
      :mode==='assinar'?'Confirmar assinatura':mode==='cancelar'?'Confirmar cancelamento':'Salvar'
    state.task={mode,item}

    if (mode==='emitir' || mode==='previa') {
      const firstDay=state.hoje.slice(0,8)+'01'
      const pair=appendText(fields,'div','')
      pair.className='rep-pair'
      field(pair,'inicio','Data inicial','date',firstDay,true)
      field(pair,'fim','Data final','date',state.hoje,true)
      if (item.codigo==='cq_operacional' || item.codigo==='westgard_pos') {
        const pairF=appendText(fields,'div','')
        pairF.className='rep-pair'
        const areaOpts=[['','Todas as áreas'],...Object.entries(typeof cqAreas!=='undefined'?cqAreas:{bioquimica:'Bioquímica',coagulacao:'Coagulação',hematologia:'Hematologia',imunologia:'Imunologia',parasitologia:'Parasitologia',microbiologia:'Microbiologia',uroanalise:'Uroanálise'})]
        field(pairF,'area','Área de CQ (opcional)','select','',false,{options:areaOpts})
        field(pairF,'equipamento','Equipamento (opcional)','text','',false,{max:120,placeholder:'Ex.: COBAS MIRA',list:'repEquipList'})
        const dl=document.createElement('datalist')
        dl.id='repEquipList'
        for (const eq of (state.equipamentos||[])) {
          const op=document.createElement('option')
          op.value=eq
          dl.append(op)
        }
        fields.append(dl)
      }
      if (mode==='emitir') {
        field(fields,'etiqueta','Etiqueta','select','Mensal',true,{options:etiquetas})
        appendText(fields,'small','A emissão oficial calcula e grava o SHA-256 do PDF. Relatórios assinados não podem ser cancelados.')
      } else {
        appendText(fields,'small','A prévia é exibida ou baixada sem gravar no acervo.')
      }
    } else if (mode==='detalhes') {
      const dl=appendText(fields,'dl','')
      for (const [k,v] of [['Situação',item.estado],['Etiqueta',item.etiqueta],
          ['Período',fmtDate(item.inicio)+' a '+fmtDate(item.fim)],['Emitido por',item.autor],
          ['Emitido em',fmtTime(item.criadoEm)],['SHA-256',item.resumo]]) {
        const div=appendText(dl,'div','')
        appendText(div,'dt',k)
        const dd=appendText(div,'dd',v)
        if (k==='SHA-256') dd.className='rep-hash'
      }
      const actions=appendText(fields,'div','')
      actions.className='hx-group rep-detail-actions'
      btn(actions,'Baixar PDF',()=>download(state,'arquivo',item.id,'relatorio-'+item.modelo+'.pdf'))
      btn(actions,'Comprovante',()=>download(state,'comprovante',item.id,'comprovante-'+item.id.slice(0,8)+'.pdf'))
      if (item.estado!=='Cancelado') btn(actions,'Etiqueta',()=>openDrawer(state,'classificar',item))
      if (item.estado==='Pendente' && state.podeAssinar) btn(actions,'Assinar',()=>openDrawer(state,'assinar',item),'primary')
      if (item.estado==='Pendente' && state.podeCancelar) btn(actions,'Cancelar',()=>openDrawer(state,'cancelar',item),'danger')

      appendText(fields,'h3','Histórico documental')
      for (const e of item.eventos) {
        const art=appendText(fields,'article','')
        appendText(art,'strong','Rev. '+e.revisao+' · '+e.acao)
        appendText(art,'small',e.nome+' ('+e.autor+') · '+fmtTime(e.criadoEm))
        if (e.registroProfissional) appendText(art,'small','Registro profissional: '+e.registroProfissional)
        if (e.detalhe) appendText(art,'p',e.detalhe)
      }
    } else if (mode==='classificar') {
      field(fields,'detalhe','Nova etiqueta','select',item.etiqueta,true,{options:etiquetas})
    } else if (mode==='assinar') {
      const notice=appendText(fields,'div','Após a assinatura, este relatório se torna imutável e não poderá ser cancelado.')
      notice.className='hx-notice'
      notice.dataset.state='warning'
      field(fields,'registroProfissional','Registro profissional (opcional · ex. CRF / CRBM / CRM)','text','',false,{max:60})
      field(fields,'senha','Confirme sua senha do portal','password','',true,{max:128})
      const lbl=appendText(fields,'label','')
      lbl.className='hx-confirm'
      const cb=document.createElement('input')
      cb.type='checkbox'
      cb.name='confirmar'
      cb.required=true
      lbl.append(cb,state.declaracao)
    } else if (mode==='cancelar') {
      appendText(fields,'p','Somente relatórios ainda pendentes podem ser cancelados. O arquivo e a trilha serão preservados.')
      field(fields,'detalhe','Motivo obrigatório do cancelamento','text','',true,{max:500})
      field(fields,'senha','Confirme sua senha do portal','password','',true,{max:128})
      const lbl=appendText(fields,'label','')
      lbl.className='hx-confirm'
      const cb=document.createElement('input')
      cb.type='checkbox'
      cb.name='confirmar'
      cb.required=true
      lbl.append(cb,'Confirmo o cancelamento administrativo deste relatório pendente.')
    }
    if (!dialog.open) dialog.showModal()
    dialog.scrollTop=0
    fields.querySelector('input,select,button')?.focus({preventScroll:true})
  }

  async function verifyHash(state,hash) {
    const out=el('repVerifyResult')
    out.replaceChildren()
    const clean=hash.trim().toLowerCase()
    if (!/^[0-9a-f]{64}$/.test(clean)) {
      const n=appendText(out,'div','Informe um código SHA-256 válido de 64 caracteres hexadecimais.')
      n.className='hx-notice'
      n.dataset.state='error'
      return
    }
    try {
      const v=await api(apiBase()+'verificar?unidade='+state.unidade+'&resumo='+clean)
      if (state!==session) return
      const n=appendText(out,'div',!v.encontrado?'Nenhum relatório arquivado nesta unidade corresponde a este SHA-256.'
        :v.estado==='Assinado'?'Documento autêntico e assinado por '+v.assinante+(v.registroProfissional?' ('+v.registroProfissional+')':'')
        :v.estado==='Cancelado'?'Documento encontrado, porém CANCELADO na trilha administrativa.'
        :'Documento autêntico e íntegro (ainda pendente de assinatura).')
      n.className='hx-notice'
      n.dataset.state=!v.encontrado||v.estado==='Cancelado'?'error':v.estado==='Assinado'?'success':'warning'
      if (v.encontrado) {
        const dl=appendText(out,'dl','')
        for (const [k,val] of [['Relatório',v.titulo],['Situação',v.estado],['Etiqueta',v.etiqueta],
            ['Período',fmtDate(v.inicio)+' a '+fmtDate(v.fim)],['Emitido por',v.autor],
            ['Assinatura',v.assinante?(v.assinante+(v.registroProfissional?' · '+v.registroProfissional:'')): 'Pendente']]) {
          const div=appendText(dl,'div','')
          appendText(div,'dt',k)
          appendText(div,'dd',val)
        }
      }
    } catch (err) {
      if (state===session) nativeFailure(err,out)
    }
  }

  function bind() {
    for (const b of document.querySelectorAll('#repTabs button'))
      b.onclick=()=>setTab(b.dataset.repTab)
    el('repUnit').onchange=el('repReload').onclick=()=>{ if (session) load(el('repUnit').value) }
    el('repSearch').oninput=el('repFilterState').onchange=el('repFilterTag').onchange=()=>{
      if (session) renderArchive(session)
    }
    if (el('repFilterModel')) el('repFilterModel').onchange=()=>{ if (session) renderArchive(session) }
    el('repVerifyBtn').onclick=()=>{ if (session) verifyHash(session,el('repVerifyHash').value) }
    el('repVerifyFile').onchange=async e=>{
      const file=e.target.files?.[0]
      if (!file || !session) return
      const buf=await file.arrayBuffer()
      const digest=await crypto.subtle.digest('SHA-256',buf)
      const hex=[...new Uint8Array(digest)].map(b=>b.toString(16).padStart(2,'0')).join('')
      el('repVerifyHash').value=hex
      await verifyHash(session,hex)
    }
    const dialog=el('repDialog')
    el('repClose').onclick=el('repCancel').onclick=()=>dialog.close()
    dialog.oncancel=e=>{ if (el('repClose').disabled) e.preventDefault() }

    el('repForm').onsubmit=async e=>{
      e.preventDefault()
      const state=session
      const submit=el('repCommit')
      if (!state?.task || submit.disabled || submit.hidden) return
      const {mode,item}=state.task
      const fd=new FormData(e.currentTarget)
      const val=k=>String(fd.get(k)??'').trim()
      el('repError').textContent=''
      submit.disabled=true
      submit.setAttribute('aria-busy','true')
      el('repClose').disabled=el('repCancel').disabled=true
      try {
        if (mode==='previa') {
          const blob=await api(apiBase()+'previa',{unidade:state.unidade,modelo:item.codigo,
            inicio:val('inicio'),fim:val('fim'),area:val('area')||null,equipamento:val('equipamento')||null},true)
          if (state!==session) return
          const link=document.createElement('a')
          link.href=URL.createObjectURL(blob)
          link.download='previa-'+item.codigo+'.pdf'
          link.click()
          setTimeout(()=>URL.revokeObjectURL(link.href),30000)
          dialog.close()
          el('repNotice').textContent='Prévia gerada sem arquivar.'
        } else if (mode==='emitir') {
          await api(apiBase()+'emitir',{unidade:state.unidade,modelo:item.codigo,
            inicio:val('inicio'),fim:val('fim'),etiqueta:val('etiqueta'),
            area:val('area')||null,equipamento:val('equipamento')||null})
          if (state!==session) return
          dialog.close()
          setTab('acervo')
          await load(state.unidade,'Relatório emitido e arquivado com SHA-256.')
        } else {
          await api(apiBase()+'acao',{unidade:state.unidade,id:item.id,revisao:item.revisao,
            resumo:item.resumo,acao:mode,detalhe:val('detalhe'),
            registroProfissional:val('registroProfissional'),
            confirmar:fd.get('confirmar')==='on',senha:String(fd.get('senha')||'')})
          if (state!==session) return
          dialog.close()
          setTab('acervo')
          await load(state.unidade,mode==='assinar'?'Relatório assinado e travado como imutável.'
            :mode==='cancelar'?'Relatório pendente cancelado.':'Etiqueta atualizada.')
        }
      } catch (err) {
        if (state!==session) return
        submit.disabled=false
        nativeFailure(err,el('repError'))
      } finally {
        submit.removeAttribute('aria-busy')
        el('repClose').disabled=el('repCancel').disabled=false
      }
    }
  }

  document.addEventListener('DOMContentLoaded',bind)
  return {open,reset}
})()

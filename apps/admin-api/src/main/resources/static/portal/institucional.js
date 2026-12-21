'use strict'

// ACC-03: Dados institucionais da organização e destinatários de relatórios no Hexxon Labs.
const institucional=(()=>{
  const el=id=>document.getElementById(id)
  let session=null

  function reset() {
    session=null
    const box=el('instWork')
    if (!box) return
    box.hidden=true
    box.replaceChildren()
  }

  function apiUrl() {
    return 'contextos/'+byId('context').value+'/institucional'
  }

  async function open() {
    const box=el('instWork')
    if (!box || !byId('context')?.value) return
    const state={data:null,dests:[]}
    session=state
    box.hidden=false
    box.replaceChildren()
    appendText(box,'h2','Dados institucionais e documentos')
    appendText(box,'p','Carregando informações institucionais da organização…')
    try {
      const d=await api(apiUrl())
      if (state!==session) return
      state.data=d
      state.dests=(d.destinatarios||[]).map(x=>({...x}))
      render(state)
    } catch (err) {
      if (state!==session) return
      box.replaceChildren()
      appendText(box,'h2','Dados institucionais e documentos')
      const msg=appendText(box,'p','')
      msg.setAttribute('role','alert')
      nativeFailure(err,msg)
    }
  }

  function addField(parent,label,name,value,max,editable,extra={}) {
    const wrap=appendText(parent,'label',label)
    wrap.className='hx-field'
    const input=appendText(wrap,'input','')
    input.name=name
    input.type=extra.type||'text'
    input.maxLength=max
    input.value=value||''
    if (extra.placeholder) input.placeholder=extra.placeholder
    input.disabled=!editable
    return input
  }

  function render(state) {
    const box=el('instWork')
    const d=state.data
    const editable=Boolean(d.podeEditar)
    box.replaceChildren()
    const head=appendText(box,'div','')
    head.className='split'
    const hWrap=appendText(head,'div','')
    appendText(hWrap,'h2','Dados institucionais e destinatários')
    appendText(hWrap,'p',editable
      ? 'Estes dados identificam automaticamente os relatórios PDF (CNES, CNPJ, Responsável Técnico e rodapé).'
      : 'Informações oficiais exibidas nos relatórios PDF da organização (edição restrita à administração).')
    if (d.revisao>0) {
      const rev=appendText(head,'small','Rev. '+d.revisao)
      rev.className='hx-tag'
    }

    const notice=appendText(box,'p','')
    notice.id='instNotice'
    notice.setAttribute('role','status')
    const errBox=appendText(box,'p','')
    errBox.id='instError'
    errBox.setAttribute('role','alert')

    const form=appendText(box,'form','')
    form.id='instForm'

    const g1=appendText(form,'div','')
    g1.className='inst-grid'
    addField(g1,'Razão social','razaoSocial',d.razaoSocial,200,editable,{placeholder:'Ex.: Laboratório Exemplo Ltda'})
    addField(g1,'CNPJ','cnpj',d.cnpj,30,editable,{placeholder:'00.000.000/0001-00'})
    addField(g1,'CNES','cnes',d.cnes,30,editable,{placeholder:'Ex.: 1234567'})

    const g2=appendText(form,'div','')
    g2.className='inst-grid'
    addField(g2,'Responsável Técnico','responsavelTecnico',d.responsavelTecnico,160,editable,{placeholder:'Nome completo'})
    addField(g2,'Conselho / Registro','registroConselho',d.registroConselho,60,editable,{placeholder:'CRF / CRBM / CRM'})
    addField(g2,'Telefone','telefone',d.telefone,50,editable,{placeholder:'(00) 0000-0000'})

    const g3=appendText(form,'div','')
    g3.className='inst-grid'
    addField(g3,'Endereço','endereco',d.endereco,300,editable,{placeholder:'Rua, número, bairro'})
    addField(g3,'Cidade / UF','cidadeUf',d.cidadeUf,120,editable,{placeholder:'Cidade - UF'})
    addField(g3,'E-mail institucional','email',d.email,200,editable,{type:'email',placeholder:'contato@laboratorio.example'})

    addField(form,'Rodapé dos relatórios PDF','rodapeDocumentos',d.rodapeDocumentos,300,editable,
      {placeholder:'Texto exibido no rodapé dos relatórios emitidos'})

    const destSection=appendText(form,'div','')
    destSection.className='inst-dests'
    const destHead=appendText(destSection,'div','')
    destHead.className='split'
    appendText(destHead,'h3','Destinatários de relatórios')
    const destList=appendText(destSection,'div','')
    destList.id='instDestList'

    function renderDests() {
      destList.replaceChildren()
      if (!state.dests.length) {
        appendText(destList,'small','Nenhum destinatário cadastrado.')
        return
      }
      state.dests.forEach((item,idx)=>{
        const row=appendText(destList,'div','')
        row.className='inst-dest-row'
        const info=appendText(row,'div','')
        appendText(info,'strong',item.nome || item.email)
        appendText(info,'small',[item.email,item.cargo].filter(Boolean).join(' · '))
        if (editable) {
          const rm=appendText(row,'button','Remover')
          rm.type='button'
          rm.className='hx-btn plain'
          rm.onclick=()=>{ state.dests.splice(idx,1); renderDests() }
        }
      })
    }
    renderDests()

    if (editable) {
      const addRow=appendText(destSection,'div','')
      addRow.className='inst-add-dest'
      const dNome=addField(addRow,'Nome','_dNome','',120,true,{placeholder:'Direção / Qualidade'})
      const dEmail=addField(addRow,'E-mail','_dEmail','',200,true,{type:'email',placeholder:'qualidade@laboratorio.example'})
      const dCargo=addField(addRow,'Cargo (opcional)','_dCargo','',80,true,{placeholder:'Responsável Técnico'})
      const addBtn=appendText(addRow,'button','Adicionar')
      addBtn.type='button'
      addBtn.className='hx-btn'
      addBtn.onclick=()=>{
        errBox.textContent=''
        const em=dEmail.value.trim().toLowerCase()
        if (!em || !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(em)) {
          errBox.textContent='Informe um e-mail válido para o destinatário.'
          return
        }
        if (state.dests.some(x=>x.email.toLowerCase()===em)) {
          errBox.textContent='Este e-mail já está na lista de destinatários.'
          return
        }
        state.dests.push({nome:dNome.value.trim(),email:em,cargo:dCargo.value.trim(),ativo:true})
        dNome.value=dEmail.value=dCargo.value=''
        renderDests()
      }

      const actions=appendText(form,'div','')
      actions.className='hx-actions inst-actions'
      const save=appendText(actions,'button','Salvar dados institucionais')
      save.type='submit'
      save.className='hx-btn primary'
      save.id='instSave'
    }

    form.onsubmit=async e=>{
      e.preventDefault()
      if (!editable || state!==session) return
      const saveBtn=el('instSave')
      saveBtn.disabled=true
      errBox.textContent=''
      notice.textContent=''
      const fd=new FormData(form)
      const val=k=>String(fd.get(k)??'').trim()
      try {
        const updated=await api(apiUrl(),{
          revisao:state.data.revisao,
          razaoSocial:val('razaoSocial'),
          cnpj:val('cnpj'),
          cnes:val('cnes'),
          responsavelTecnico:val('responsavelTecnico'),
          registroConselho:val('registroConselho'),
          endereco:val('endereco'),
          cidadeUf:val('cidadeUf'),
          telefone:val('telefone'),
          email:val('email'),
          rodapeDocumentos:val('rodapeDocumentos'),
          destinatarios:state.dests
        })
        if (state!==session) return
        state.data=updated
        state.dests=(updated.destinatarios||[]).map(x=>({...x}))
        render(state)
        el('instNotice').textContent='Dados institucionais salvos. Os próximos PDFs já usarão estas informações.'
      } catch (err) {
        if (state!==session) return
        saveBtn.disabled=false
        nativeFailure(err,errBox)
      }
    }

    // ACC-01: Segurança da conta (troca de senha própria e encerramento de outras sessões).
    const sec=appendText(box,'div','')
    sec.className='inst-dests'
    sec.id='accountSecurity'
    appendText(sec,'h3','Segurança da conta')
    appendText(sec,'p','Altere sua senha ou encerre sessões ativas em outros navegadores e dispositivos.')
    const secNotice=appendText(sec,'p','')
    secNotice.id='secNotice'
    secNotice.setAttribute('role','status')
    const secErr=appendText(sec,'p','')
    secErr.id='secError'
    secErr.setAttribute('role','alert')

    const pwdForm=appendText(sec,'form','')
    pwdForm.id='portalPwdForm'
    const pg=appendText(pwdForm,'div','')
    pg.className='inst-grid'
    const fAtual=addField(pg,'Senha atual','atual','',128,true,{type:'password',placeholder:'Sua senha atual'})
    fAtual.required=true
    fAtual.autocomplete='current-password'
    const fNova=addField(pg,'Nova senha (15 a 128 caracteres)','nova','',128,true,{type:'password',placeholder:'Mínimo 15 caracteres'})
    fNova.required=true
    fNova.autocomplete='new-password'
    const fConf=addField(pg,'Confirmar nova senha','confirmar','',128,true,{type:'password',placeholder:'Repita a nova senha'})
    fConf.required=true
    fConf.autocomplete='new-password'

    const secActions=appendText(pwdForm,'div','')
    secActions.className='hx-group inst-actions'
    const pwdBtn=appendText(secActions,'button','Alterar minha senha')
    pwdBtn.type='submit'
    pwdBtn.className='hx-btn primary'
    pwdBtn.id='portalPwdSave'
    const revBtn=appendText(secActions,'button','Encerrar outras sessões')
    revBtn.type='button'
    revBtn.className='hx-btn'
    revBtn.id='portalRevokeSessions'

    pwdForm.onsubmit=async e=>{
      e.preventDefault()
      if (state!==session) return
      secErr.textContent=''
      secNotice.textContent=''
      if (fNova.value!==fConf.value) {
        secErr.textContent='A confirmação da nova senha não coincide.'
        return
      }
      pwdBtn.disabled=true
      try {
        await api('contextos/'+byId('context').value+'/senha',{atual:fAtual.value,nova:fNova.value})
        if (state!==session) return
        fAtual.value=fNova.value=fConf.value=''
        secNotice.textContent='Senha atualizada. Outras sessões ativas foram encerradas.'
      } catch (err) {
        if (state===session) nativeFailure(err,secErr)
      } finally {
        if (state===session) pwdBtn.disabled=false
      }
    }

    revBtn.onclick=async()=>{
      if (state!==session) return
      secErr.textContent=''
      secNotice.textContent=''
      revBtn.disabled=true
      try {
        await api('contextos/'+byId('context').value+'/revogar-sessoes',{})
        if (state!==session) return
        secNotice.textContent='Todas as outras sessões desta conta foram encerradas.'
      } catch (err) {
        if (state===session) nativeFailure(err,secErr)
      } finally {
        if (state===session) revBtn.disabled=false
      }
    }
  }

  return {open,reset}
})()

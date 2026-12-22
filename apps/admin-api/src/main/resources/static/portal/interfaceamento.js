'use strict'

const interfaceamento = (() => {
  const el = id => document.getElementById(id)
  let state = null
  let pollTimer = null
  let activeTab = 'rotina'
  let reqSeq = 0

  const basePath = () => labsPath() + 'interfaceamento'

  function stopPoll() {
    if (pollTimer) { clearInterval(pollTimer); pollTimer = null }
  }

  function reset() {
    stopPoll()
    reqSeq++
    state = null
    activeTab = 'rotina'
    const work = el('intWork')
    if (work) work.hidden = true
    const dlg = el('intDialog')
    if (dlg?.open) dlg.close()
  }

  function fmtDateTime(iso) {
    if (!iso) return 'Nunca'
    return new Date(iso).toLocaleString('pt-BR')
  }

  function fmtTime(iso) {
    if (!iso) return ''
    return new Date(iso).toLocaleTimeString('pt-BR', {hour:'2-digit', minute:'2-digit', second:'2-digit'})
  }

  function btn(parent, label, onClick, cls = '') {
    const b = appendText(parent, 'button', label)
    b.type = 'button'
    b.className = 'hx-btn ' + cls
    b.onclick = onClick
    return b
  }

  function setCrumb(machineName) {
    if (machineName) {
      byId('crumb').textContent = 'Equipamentos / Interfaceamento / ' + machineName
      byId('viewTitle').textContent = machineName
      document.title = machineName + ' · Interfaceamento · Hexxon Labs'
    } else {
      byId('crumb').textContent = 'Equipamentos / Interfaceamento'
      byId('viewTitle').textContent = 'Interfaceamento'
      document.title = 'Interfaceamento · Hexxon Labs'
    }
  }

  async function open(options) {
    stopPoll()
    const seq = ++reqSeq
    el('intWork').hidden = false
    el('intListView').hidden = false
    el('intMachineView').hidden = true
    el('intNotice').textContent = 'Carregando máquinas…'
    setCrumb(null)
    state = {
      unidade: options?.unidade || null,
      unidades: [],
      modelos: [],
      maquinas: [],
      maquinaId: options?.maquinaId || null,
      detalhe: null,
      escolhas: {},
      mapeamentoCq: {},
      ultimoLote: null,
      tokenRecente: null
    }
    await loadList(seq)
    if (state?.maquinaId && seq === reqSeq) {
      await openMachine(state.maquinaId)
    }
  }

  async function loadList(seq = ++reqSeq) {
    const cur = state
    if (!cur) return
    el('intNotice').textContent = 'Carregando…'
    try {
      const qs = cur.unidade ? '?unidade=' + encodeURIComponent(cur.unidade) : ''
      const data = await api(basePath() + qs)
      if (seq !== reqSeq || state !== cur) return
      cur.unidades = data.unidades || []
      cur.unidade = data.unidade
      cur.hoje = data.hoje
      cur.modelos = data.modelos || []
      cur.maquinas = data.maquinas || []
      const sel = el('intUnit')
      sel.replaceChildren(...cur.unidades.map(u => new Option(u.nome, u.id)))
      sel.value = cur.unidade
      sel.parentElement.hidden = cur.unidades.length <= 1
      el('intNotice').textContent = ''
      renderList()
    } catch (err) {
      if (seq === reqSeq) el('intNotice').textContent = err.message
    }
  }

  function renderList() {
    const cur = state
    if (!cur) return
    const list = el('intMachineList')
    list.replaceChildren()
    if (!cur.maquinas.length) {
      appendText(list, 'p', 'Nenhuma máquina cadastrada para interfaceamento nesta unidade. Clique em "+ Adicionar Máquina" para começar.')
      return
    }
    for (const m of cur.maquinas) {
      const row = appendText(list, 'article', '')
      row.className = 'int-machine-row'
      row.onclick = () => openMachine(m.id)

      const info = appendText(row, 'div', '')
      const titleBtn = btn(info, m.nome, e => { e.stopPropagation(); openMachine(m.id) }, 'plain lab-link')
      titleBtn.setAttribute('aria-label', 'Abrir ' + m.nome)
      appendText(info, 'small', [m.modeloNome, m.localizacao || 'Localização não informada'].join(' · '))
      appendText(info, 'small', 'Serial ' + m.portaSerial + ' · ' + m.baudRate + ' bps · Token ' + m.tokenPrefixo)

      const conn = appendText(row, 'div', '')
      const dot = appendText(conn, 'span', m.conectada ? 'Conectada' : 'Aguardando coletor')
      dot.className = 'int-status-dot'
      dot.dataset.online = String(Boolean(m.conectada))
      appendText(conn, 'small', m.ultimoSinal ? 'Último sinal: ' + fmtDateTime(m.ultimoSinal) : 'Sem transmissão ainda')

      const counts = appendText(row, 'div', '')
      counts.className = 'int-machine-counts'
      for (const [label, val] of [
        ['CQ (PRO IN)', m.pendentesCq],
        ['Pacientes', m.pendentesPacientes],
        ['Histórico', m.lotesConferidos]
      ]) {
        const box = appendText(counts, 'div', '')
        appendText(box, 'small', label)
        appendText(box, 'strong', String(val))
      }

      const actions = appendText(row, 'div', '')
      btn(actions, 'Abrir →', e => { e.stopPropagation(); openMachine(m.id) }, 'primary')
    }
  }

  function openAddMachineModal() {
    const cur = state
    if (!cur) return
    const dlg = el('intDialog')
    el('intDialogTitle').textContent = 'Adicionar Máquina'
    el('intDialogSub').textContent = 'Cadastre o equipamento para iniciar o interfaceamento.'
    el('intDialogError').textContent = ''
    const body = el('intDialogBody')
    body.replaceChildren()

    const form = appendText(body, 'form', '')
    const lNome = appendText(form, 'label', 'Nome da Máquina')
    lNome.className = 'hx-field'
    const iNome = appendText(lNome, 'input', '')
    iNome.name = 'nome'; iNome.required = true; iNome.maxLength = 100
    iNome.placeholder = 'Ex.: COBAS MIRA 01'

    const lLoc = appendText(form, 'label', 'Localização da Máquina')
    lLoc.className = 'hx-field'
    const iLoc = appendText(lLoc, 'input', '')
    iLoc.name = 'localizacao'; iLoc.maxLength = 128
    iLoc.placeholder = 'Ex.: Setor Bioquímica · Bancada 1'

    const lMod = appendText(form, 'label', 'Selecionar Máquina')
    lMod.className = 'hx-field'
    const sMod = appendText(lMod, 'select', '')
    sMod.name = 'modelo'; sMod.required = true
    for (const mod of cur.modelos) {
      sMod.add(new Option(mod.nome + ' (' + mod.fabricante + ')', mod.codigo))
    }

    const actions = appendText(form, 'div', '')
    actions.className = 'hx-actions'
    btn(actions, 'Cancelar', () => dlg.close())
    const submit = appendText(actions, 'button', 'Adicionar Máquina')
    submit.type = 'submit'
    submit.className = 'hx-btn primary'

    form.onsubmit = async e => {
      e.preventDefault()
      submit.disabled = true
      el('intDialogError').textContent = ''
      try {
        const res = await api(basePath() + '/maquinas', {
          unidade: cur.unidade,
          nome: iNome.value.trim(),
          localizacao: iLoc.value.trim(),
          modelo: sMod.value
        })
        cur.tokenRecente = res.token
        dlg.close()
        await loadList()
        await openMachine(res.id)
      } catch (err) {
        submit.disabled = false
        el('intDialogError').textContent = err.message
      }
    }
    dlg.showModal()
    iNome.focus()
  }

  async function openMachine(id) {
    stopPoll()
    const cur = state
    if (!cur) return
    cur.maquinaId = id
    cur.escolhas = {}
    cur.mapeamentoCq = {}
    cur.dataCQ=null
    cur.ultimoLote = null
    activeTab = 'rotina'
    el('intListView').hidden = true
    el('intMachineView').hidden = false
    updateTabButtons()
    await refreshMachine(true)
    startPoll()
  }

  function backToList() {
    stopPoll()
    if (!state) return
    state.maquinaId = null
    state.detalhe = null
    state.ultimoLote = null
    el('intMachineView').hidden = true
    el('intListView').hidden = false
    setCrumb(null)
    loadList()
  }

  function startPoll() {
    stopPoll()
    pollTimer = setInterval(() => {
      if (!state?.maquinaId || el('intWork').hidden || activeTab !== 'rotina') return
      if (el('intDialog')?.open) return
      const active = document.activeElement
      if (active && ['SELECT', 'INPUT', 'TEXTAREA'].includes(active.tagName) && el('intTabContent').contains(active)) return
      refreshMachine(false)
    }, 5000)
  }

  function updateTabButtons() {
    for (const b of document.querySelectorAll('#intTabs button')) {
      b.setAttribute('aria-pressed', String(b.dataset.intTab === activeTab))
    }
  }

  async function switchTab(tab) {
    activeTab = tab
    updateTabButtons()
    if (tab === 'rotina') {
      await refreshMachine(true)
      startPoll()
    } else {
      stopPoll()
      if (tab === 'txt') await renderTxtTab()
      else if (tab === 'historico') await renderHistoricoTab()
      else if (tab === 'config') await renderConfigTab()
    }
  }

  async function refreshMachine(showLoading = false) {
    const cur = state
    if (!cur?.maquinaId) return
    const seq = ++reqSeq
    if (showLoading) el('intTabContent').textContent = 'Carregando rotina…'
    try {
      const data = await api(basePath() + '/maquinas/' + cur.maquinaId + '?unidade=' + encodeURIComponent(cur.unidade)+(cur.dataCQ?'&data='+cur.dataCQ:''))
      if (seq !== reqSeq || state !== cur || cur.maquinaId !== data.maquina.id) return
      const fila=JSON.stringify([...data.gruposCq,...data.gruposPacientes.flatMap(p=>p.exames)].flatMap(g=>g.leituras.map(l=>l.id)))
      if(cur.fila!==fila){cur.requisicao=null;cur.fila=fila}
      cur.detalhe = data
      setCrumb(data.maquina.nome)
      renderMachineHeader(data.maquina)
      if (activeTab === 'rotina') renderRotinaTab(data)
    } catch (err) {
      if (seq === reqSeq) el('intNotice').textContent = err.message
    }
  }

  function renderMachineHeader(m) {
    el('intMachineMeta').replaceChildren()
    const dot = appendText(el('intMachineMeta'), 'span', m.conectada ? 'Conectada (tempo real)' : 'Aguardando sinal do coletor')
    dot.className = 'int-status-dot'
    dot.dataset.online = String(Boolean(m.conectada))
    appendText(el('intMachineMeta'), 'small', [m.modeloNome, m.localizacao || 'Sem localização', m.portaSerial + ' · ' + m.baudRate + ' bps'].join(' · '))
    if (m.ultimoSinal) appendText(el('intMachineMeta'), 'small', 'Último sinal: ' + fmtDateTime(m.ultimoSinal))
  }

  function renderRotinaTab(data) {
    const cur = state
    const host = el('intTabContent')
    host.replaceChildren()

    // Banner de lote recém-conferido (download / impressão enxuta + atalho Bioquímica CQ)
    if (cur.ultimoLote) {
      const b = appendText(host, 'section', '')
      b.className = 'int-banner'
      const l = cur.ultimoLote
      appendText(b, 'strong', 'Conferência registrada com sucesso!')
      appendText(b, 'p',
        'Pacientes: ' + l.totalPacientes + ' (' + l.totalExames + ' exames) · ' +
        'Controle de Qualidade (PRO IN): ' + l.totalCq +
        (l.cqEnviados ? ' · ' + l.cqEnviados + ' enviado(s) ao Controle de Qualidade (Bioquímica).' : '.'))
      const acts = appendText(b, 'div', '')
      acts.className = 'hx-group'
      if (l.totalPacientes > 0) {
        acoesPdf(acts, l.loteId, l.dataRotina)
      }
      if (l.cqEnviados > 0) {
        btn(acts, 'Ir para Controle de Qualidade (Bioquímica) →', () => goLab('qualidade', {destino: {area: 'bioquimica'}}))
      }
      btn(acts, 'Fechar aviso', () => { cur.ultimoLote = null; renderRotinaTab(data) }, 'plain')
    }

    // Token recém-criado ao adicionar máquina
    if (cur.tokenRecente) {
      const tb = appendText(host, 'section', '')
      tb.className = 'int-token-box'
      appendText(tb, 'strong', 'Máquina cadastrada! Baixe o App Coletor para conectar o COBAS MIRA em tempo real:')
      appendText(tb, 'code', cur.tokenRecente)
      const g = appendText(tb, 'div', '')
      g.className = 'hx-group'
      btn(g, 'Baixar App Coletor (.py)', () => downloadCollector('py', cur.tokenRecente), 'primary')
      btn(g, 'Baixar Inicializador Windows (.bat)', () => downloadCollector('bat', cur.tokenRecente))
      btn(g, 'Copiar token', () => navigator.clipboard?.writeText(cur.tokenRecente))
      btn(g, 'Ocultar token', () => { cur.tokenRecente = null; renderRotinaTab(data) }, 'plain')
    }

    const totalPendentes = data.totalPendentesCq + data.totalPendentesPacientes
    if (totalPendentes === 0) {
      const empty = appendText(host, 'section', '')
      empty.className = 'hx-panel'
      appendText(empty, 'h3', 'Aguardando resultados do COBAS MIRA')
      appendText(empty, 'p', 'A rotina está conectada e escutando continuamente. Resultados de PRO IN (Controle de Qualidade) e Pacientes aparecerão aqui automaticamente separados. PRO EX e erros são filtrados automaticamente.')
      const acts = appendText(empty, 'div', '')
      acts.className = 'hx-group'
      btn(acts, 'Simular envio COBAS MIRA (teste)', () => ingestSimulation())
      btn(acts, 'Ir para Configuração / Coletor', () => switchTab('config'), 'plain')
      return
    }

    const dia=cqField(host,'dataRotina','Data da rotina','date',data.hoje)
    dia.parentElement.className='hx-field'
    dia.max=cur.hoje
    dia.onchange=()=>{
      if(!dia.value || !dia.checkValidity()) return
      cur.dataCQ=dia.value
      cur.materiais={};cur.limites={};cur.motivos={};cur.requisicao=null
      refreshMachine(true)
    }
    // 1. CONTROLE DE QUALIDADE (PRO IN)
    const cqSec = appendText(host, 'section', '')
    cqSec.className = 'hx-panel'
    const cqHead = appendText(cqSec, 'div', '')
    cqHead.className = 'int-section-head'
    appendText(cqHead, 'h3', 'Controle de Qualidade (PRO IN)')
    appendText(cqHead, 'span', data.gruposCq.length + (data.gruposCq.length === 1 ? ' exame' : ' exames')).className = 'hx-tag'

    cur.mapeamentoCq={}
    if (!data.gruposCq.length) {
      appendText(cqSec, 'p', 'Nenhum resultado de PRO IN pendente no momento.')
    } else {
      cur.materiais ??= {}
      cur.limites ??= {}
      cur.motivos ??= {}
      const conjuntos=new Set()
      const selecionados=new Set()
      for (const g of data.gruposCq) {
        const l=g.leituras[0]
        const conjunto=g.chave.slice(0,g.chave.lastIndexOf('|'))
        const canal=g.identificador.trim().toUpperCase().replace(/[ _-]+/g,' ').match(/^PRO ?IN(?: N?([12]))?$/)
        const candidatos=data.referenciasBioquimica.filter(r=>canal && (!l.materialEscolhido || l.materialEscolhido===r.materialId) && (!canal[1] || +canal[1]===r.canal))
        const materiais=new Map(candidatos.map(r=>[r.materialId,r.nivel+' · Lote '+r.lote]))
        if (!conjuntos.has(conjunto) && data.podeEnviarCq && !l.intermediario) {
          conjuntos.add(conjunto)
          const label=appendText(cqSec,'label',g.identificador+' · Material do conjunto')
          label.className='hx-field'
          const select=appendText(label,'select','')
          if(materiais.size!==1) select.add(new Option(materiais.size?'Escolha o material':'Sem material compatível',''))
          for(const [id,nome] of materiais) select.add(new Option(nome,id))
          if(l.materialEscolhido) select.disabled=true
          if(materiais.size===1) cur.materiais[conjunto]=select.value
          else select.value=cur.materiais[conjunto] || ''
          select.onchange=()=>{
            cur.materiais[conjunto]=select.value
            for(const x of data.gruposCq) if(x.chave.startsWith(conjunto+'|')) delete cur.limites[x.chave]
            renderRotinaTab(data)
          }
        }
        const card = appendText(cqSec, 'article', '')
        card.className = 'int-cq-item'
        card.dataset.groupKey = g.chave

        const grid = appendText(card, 'div', '')
        grid.className = 'int-cq-row'

        const left = appendText(grid, 'div', '')
        appendText(left, 'strong', g.identificador + ' · ' + g.exame)
        if (g.leituras.length === 1) {
          const l = g.leituras[0]
          const line = appendText(left, 'div', '')
          line.style.marginTop = '6px'
          appendText(line, 'span', l.valorTexto + (l.unidadeMedida ? ' ' + l.unidadeMedida : '')).className = 'int-single-pill'
          if(l.bandeira) appendText(line,'small',l.bandeira)
          appendText(line, 'small', '  Recebido às ' + fmtTime(l.recebidoEm))
        } else {
          renderDuplicateBox(left, g)
        }

        const right = appendText(grid, 'div', '')
        if (data.podeEnviarCq) {
          const opcoes=candidatos.filter(r=>r.materialId===cur.materiais[conjunto] &&
            r.codigo?.toUpperCase()===g.exame.trim().toUpperCase() && r.medida.toUpperCase()===g.unidadeMedida.trim().toUpperCase())
          if(l.intermediario) {
            appendText(right,'small','Intermediário pendente · aguarde o relatório final ou revise a divergência.')
            for(const parcial of g.leituras) btn(right,'Revisar parcial de '+parcial.valorTexto,()=>{
              const dlg=el('intDialog'), body=el('intDialogBody')
              el('intDialogTitle').textContent='Revisar relatório intermediário'
              el('intDialogSub').textContent=g.identificador+' · '+g.exame+' · '+parcial.valorTexto+' '+parcial.unidadeMedida
              el('intDialogError').textContent=''
              body.replaceChildren()
              appendText(body,'p','Encerrar este parcial mantém o original no TXT. Nenhuma medição será criada por esta ação.')
              const motivo=cqField(body,'motivo','Justificativa','text','',240)
              motivo.parentElement.className='hx-field'
              const save=btn(body,'Encerrar parcial',async()=>{
                if(!motivo.reportValidity()) return
                save.disabled=true
                try {
                  await api(basePath()+'/maquinas/'+cur.maquinaId+'/revisar-parcial',{unidade:cur.unidade,leitura:parcial.id,motivo:motivo.value})
                  dlg.close()
                  await refreshMachine(true)
                } catch(e){el('intDialogError').textContent=e.message}
                finally {save.disabled=false}
              },'primary')
              dlg.showModal()
            })
          }
          else if(data.gruposCq.some(x=>x.exame===g.exame && x.identificador===g.identificador &&
            x.leituras.some(a=>a.intermediario && a.posicao===l.posicao && a.dataRotina===l.dataRotina &&
              (a.txtId===l.txtId?a.bloco<l.bloco:a.recebidoEm<=l.recebidoEm))))
            appendText(right,'small','Retido · revise a divergência com o relatório intermediário.')
          else if(l.diaEscolhido && l.diaEscolhido!==data.hoje) appendText(right,'small','Retido · selecione a data do conjunto '+localDate(l.diaEscolhido))
          else if(opcoes.length!==1) appendText(right,'small','Retido · confira material, vigência, nome na máquina e unidade.')
          else {
            const r=opcoes[0]
            cur.mapeamentoCq[g.chave]=r.id
            appendText(right,'strong',r.nome+' — '+r.nivel)
            appendText(right,'small','Alvo '+cqNumber(r.alvo)+' · DP '+cqNumber(r.dp)+' · '+r.medida)
            cur.destinos??={}
            if(cur.destinos[g.chave]!==r.id) delete cur.limites[g.chave]
            cur.destinos[g.chave]=r.id
            const cv=cqField(right,'limite','CV limite (%)','number',cur.limites[g.chave]??r.limite??'')
            cv.parentElement.className='hx-field'
            cv.min=0
            cv.oninput=()=>{cur.limites[g.chave]=cv.value}
            cv.oninput()
            if(r.repetida || selecionados.has(r.id)){
              const motivo=cqField(right,'motivo','Nova dosagem · justificativa','text',cur.motivos[g.chave]||'',240)
              motivo.parentElement.className='hx-field'
              motivo.oninput=()=>{cur.motivos[g.chave]=motivo.value}
            }
            selecionados.add(r.id)
          }
        } else {
          appendText(right, 'small', 'Seu vínculo não possui permissão para gravar diretamente no CQ.')
        }
      }
    }

    // 2. RESULTADOS DE PACIENTES
    const pacSec = appendText(host, 'section', '')
    pacSec.className = 'hx-panel'
    const pacHead = appendText(pacSec, 'div', '')
    pacHead.className = 'int-section-head'
    appendText(pacHead, 'h3', 'Resultados de Pacientes')
    appendText(pacHead, 'span', data.gruposPacientes.length + (data.gruposPacientes.length === 1 ? ' paciente' : ' pacientes')).className = 'hx-tag'

    if (!data.gruposPacientes.length) {
      appendText(pacSec, 'p', 'Nenhum resultado de paciente pendente no momento.')
    } else {
      for (const p of data.gruposPacientes) {
        const card = appendText(pacSec, 'article', '')
        card.className = 'int-pac-card'
        appendText(card, 'strong', p.identificador)

        const simples = p.exames.filter(ex => ex.leituras.length === 1)
        const duplicados = p.exames.filter(ex => ex.leituras.length > 1)

        if (simples.length) {
          const pills = appendText(card, 'div', '')
          pills.className = 'int-pac-exams'
          for (const ex of simples) {
            const l = ex.leituras[0]
            appendText(pills, 'span', ex.exame + ': ' + l.valorTexto + (l.unidadeMedida ? ' ' + l.unidadeMedida : '')).className = 'int-single-pill'
          }
        }
        if (duplicados.length) {
          const dups = appendText(card, 'div', '')
          dups.className = 'int-pac-dup-list'
          for (const ex of duplicados) renderDuplicateBox(dups, ex)
        }
      }
    }

    // Barra fixa de conferência
    const bar = appendText(host, 'div', '')
    bar.className = 'int-confirm-bar'

    const leftBar = appendText(bar, 'div', '')
    let sendCqCheck = null
    if (data.podeEnviarCq && data.gruposCq.length) {
      const chkLab = appendText(leftBar, 'label', '')
      chkLab.style.display = 'inline-flex'
      chkLab.style.alignItems = 'center'
      chkLab.style.gap = '8px'
      sendCqCheck = document.createElement('input')
      sendCqCheck.type = 'checkbox'
      sendCqCheck.checked = true
      chkLab.append(sendCqCheck, document.createTextNode('Registrar PRO IN automaticamente no Controle de Qualidade (Bioquímica)'))
    } else {
      appendText(leftBar, 'small', 'Ao conferir, você poderá imprimir a folha A4 com ou sem resultados. Use tamanho real (100%).')
    }

    const acts = appendText(bar, 'div', '')
    acts.className = 'hx-group'
    btn(acts, 'Conferir todos', () => confirmRoutine(data, sendCqCheck ? sendCqCheck.checked : false), 'primary')
  }

  function renderDuplicateBox(parent, grupo) {
    const cur = state
    const box = appendText(parent, 'div', '')
    box.className = 'int-dup-box'
    box.dataset.dupKey = grupo.chave
    appendText(box, 'span', grupo.exame + ' · ' + grupo.leituras.length + ' resultados recebidos — escolha qual deve "Passar":').className = 'int-dup-title'
    const opts = appendText(box, 'div', '')
    opts.className = 'int-dup-options'
    for (const l of grupo.leituras) {
      const lab = appendText(opts, 'label', '')
      lab.className = 'int-dup-opt'
      const radio = document.createElement('input')
      radio.type = 'radio'
      radio.name = 'dup_' + grupo.chave
      radio.value = l.id
      radio.checked = cur.escolhas[grupo.chave] === l.id
      radio.onchange = () => {
        cur.escolhas[grupo.chave] = l.id
        box.classList.remove('missing')
      }
      lab.append(
        radio,
        document.createTextNode(l.valorTexto + (l.unidadeMedida ? ' ' + l.unidadeMedida : '') + ' (' + fmtTime(l.recebidoEm) + ')')
      )
    }
  }

  async function confirmRoutine(data, enviarParaCq) {
    const cur = state
    if (!cur?.maquinaId) return
    el('intNotice').textContent = ''

    // Verifica se todas as duplicatas foram escolhidas
    const faltando = []
    for (const g of data.gruposCq) {
      if (enviarParaCq && cur.mapeamentoCq[g.chave] && g.leituras.length > 1 && !cur.escolhas[g.chave]) faltando.push(g.chave)
    }
    for (const p of data.gruposPacientes) {
      for (const ex of p.exames) {
        if (ex.leituras.length > 1 && !cur.escolhas[ex.chave]) faltando.push(ex.chave)
      }
    }
    if (faltando.length) {
      el('intNotice').textContent = 'Selecione qual resultado deve "Passar" nos exames com resultados repetidos destacados em vermelho.'
      for (const key of faltando) {
        const box = el('intTabContent').querySelector('[data-dup-key="' + CSS.escape(key) + '"]')
        if (box) box.classList.add('missing')
      }
      const first = el('intTabContent').querySelector('.int-dup-box.missing')
      first?.scrollIntoView({behavior: 'smooth', block: 'center'})
      return
    }

    const mapaCqLimpo = {}
    for (const [k, v] of Object.entries(cur.mapeamentoCq)) {
      if (v && enviarParaCq) {
        if(cur.limites[k]==='' || !Number.isFinite(+cur.limites[k]) || +cur.limites[k]<0){
          el('intNotice').textContent='Preencha o CV limite de cada resultado antes de conferir.'
          return
        }
        mapaCqLimpo[k]=v
      }
    }

    try {
      const resp = await api(basePath() + '/maquinas/' + cur.maquinaId + '/conferir', {
        unidade: cur.unidade,
        dataRotina: data.hoje,
        rodada: data.maquina.nome,
        enviarParaCq,
        escolhas: cur.escolhas,
        mapeamentoCq: mapaCqLimpo,
        limites:Object.fromEntries(Object.keys(mapaCqLimpo).map(k=>[k,+cur.limites[k]])),
        motivos:cur.motivos,
        requisicao:cur.requisicao ??= crypto.randomUUID(),
        previa:[...data.gruposCq,...data.gruposPacientes.flatMap(p=>p.exames)].flatMap(g=>g.leituras.map(l=>l.id))
      })
      cur.escolhas = {}
      cur.mapeamentoCq = {}
      cur.requisicao=null
      cur.ultimoLote = resp
      await refreshMachine(true)
    } catch (err) {
      el('intNotice').textContent = err.message
    }
  }

  function acoesPdf(grupo, loteId, data) {
    btn(grupo, 'Baixar PDF de pacientes', () => downloadPatientPdf(loteId, data), 'primary')
    btn(grupo, 'Imprimir resultados', () => downloadPatientPdf(loteId, data, true))
    btn(grupo, 'Folha sem resultados', () => downloadPatientPdf(loteId, data, true, true))
  }

  async function downloadPatientPdf(loteId, data, imprimir = false, semResultados = false) {
    const cur = state
    if (!cur?.maquinaId) return
    const janela = imprimir ? window.open('about:blank', '_blank') : null
    if (janela) janela.opener = null
    try {
      const url = basePath() + '/maquinas/' + cur.maquinaId + '/lotes/' + loteId +
        '/pdf?unidade=' + encodeURIComponent(cur.unidade) + (imprimir ? '&imprimir=true' : '') +
        (semResultados ? '&semResultados=true' : '')
      const blob = await api(url, undefined, true)
      const blobUrl = URL.createObjectURL(blob)
      if (janela && !janela.closed) {
        janela.location.replace(blobUrl)
      } else {
        const a = document.createElement('a')
        a.href = blobUrl
        a.download = (semResultados ? 'folha-sem-resultados-' : 'pacientes-cobas-') + (data || 'rotina') + '.pdf'
        a.click()
      }
      setTimeout(() => URL.revokeObjectURL(blobUrl), 60000)
    } catch (err) {
      janela?.close()
      el('intNotice').textContent = err.message
    }
  }

  async function downloadCollector(formato, token) {
    const cur = state
    if (!cur?.maquinaId) return
    try {
      const qs = new URLSearchParams({unidade: cur.unidade, formato})
      if (token) qs.set('token', token)
      const blob = await api(basePath() + '/maquinas/' + cur.maquinaId + '/coletor?' + qs.toString(), undefined, true)
      const a = document.createElement('a')
      a.href = URL.createObjectURL(blob)
      a.download = formato === 'bat' ? 'iniciar_coletor_cobas.bat' : 'hexxon_coletor_cobas.py'
      a.click()
      setTimeout(() => URL.revokeObjectURL(a.href), 30000)
    } catch (err) {
      el('intNotice').textContent = err.message
    }
  }

  async function renderTxtTab() {
    const cur = state
    if (!cur?.maquinaId) return
    const host = el('intTabContent')
    host.textContent = 'Carregando TXT bruto…'
    try {
      const itens = await api(basePath() + '/maquinas/' + cur.maquinaId + '/txt?unidade=' + encodeURIComponent(cur.unidade))
      if (activeTab !== 'txt' || state !== cur) return
      host.replaceChildren()
      const panel = appendText(host, 'section', '')
      panel.className = 'hx-panel'
      const head = appendText(panel, 'div', '')
      head.className = 'int-section-head'
      appendText(head, 'h3', 'Rotina TXT (original do COBAS MIRA)')
      const brutoCompleto = itens.map(i => i.conteudo).join('\n\n')
      const acts = appendText(head, 'div', '')
      acts.className = 'hx-group'
      btn(acts, 'Copiar TXT', () => navigator.clipboard?.writeText(brutoCompleto)).disabled = !itens.length
      btn(acts, 'Baixar .txt', () => {
        const blob = new Blob([brutoCompleto], {type: 'text/plain;charset=utf-8'})
        const a = document.createElement('a')
        a.href = URL.createObjectURL(blob)
        a.download = 'cobas-mira-rotina.txt'
        a.click()
        setTimeout(() => URL.revokeObjectURL(a.href), 30000)
      }).disabled = !itens.length

      if (!itens.length) {
        appendText(panel, 'p', 'Nenhum TXT recebido desta máquina ainda.')
        return
      }
      const pre = appendText(panel, 'pre', brutoCompleto)
      pre.className = 'int-txt-pre'
    } catch (err) {
      host.textContent = err.message
    }
  }

  async function renderHistoricoTab() {
    const cur = state
    if (!cur?.maquinaId) return
    const host = el('intTabContent')
    host.textContent = 'Carregando histórico…'
    try {
      const lotes = await api(basePath() + '/maquinas/' + cur.maquinaId + '/historico?unidade=' + encodeURIComponent(cur.unidade))
      if (activeTab !== 'historico' || state !== cur) return
      host.replaceChildren()
      const panel = appendText(host, 'section', '')
      panel.className = 'hx-panel'
      appendText(panel, 'h3', 'Histórico de conferências')
      if (!lotes.length) {
        appendText(panel, 'p', 'Nenhuma conferência registrada no histórico ainda.')
        return
      }
      const table = appendText(panel, 'table', '')
      table.className = 'int-table'
      const thead = appendText(table, 'thead', '')
      const hr = appendText(thead, 'tr', '')
      for (const h of ['Data / Hora', 'Responsável', 'CQ (PRO IN)', 'Pacientes', 'Exames', 'CQ Bioquímica', 'Ações']) {
        appendText(hr, 'th', h)
      }
      const tbody = appendText(table, 'tbody', '')
      for (const l of lotes) {
        const tr = appendText(tbody, 'tr', '')
        appendText(tr, 'td', fmtDateTime(l.conferidoEm))
        appendText(tr, 'td', l.conferidoPor)
        appendText(tr, 'td', String(l.totalCq))
        appendText(tr, 'td', String(l.totalPacientes))
        appendText(tr, 'td', String(l.totalExames))
        const tdCq = appendText(tr, 'td', '')
        const tag = appendText(tdCq, 'span', l.cqEnviados > 0 ? l.cqEnviados + ' registrado(s)' : 'Não enviado')
        tag.className = 'hx-tag'
        tag.dataset.state = l.cqEnviados > 0 ? 'success' : 'default'
        const tdAct = appendText(tr, 'td', '')
        const grp = appendText(tdAct, 'div', '')
        grp.className = 'hx-group'
        btn(grp, 'Ver detalhes', () => openHistoryPopup(l.id))
        if (l.totalPacientes > 0) btn(grp, 'PDF de pacientes', () => downloadPatientPdf(l.id, l.dataRotina), 'plain')
      }
    } catch (err) {
      host.textContent = err.message
    }
  }

  async function openHistoryPopup(loteId) {
    const cur = state
    if (!cur?.maquinaId) return
    const dlg = el('intDialog')
    el('intDialogTitle').textContent = 'Detalhes da conferência'
    el('intDialogSub').textContent = 'Carregando…'
    el('intDialogError').textContent = ''
    const body = el('intDialogBody')
    body.replaceChildren()
    dlg.showModal()
    try {
      const data = await api(basePath() + '/maquinas/' + cur.maquinaId + '/historico/' + loteId + '?unidade=' + encodeURIComponent(cur.unidade))
      const l = data.lote
      const r = data.resumo || {}
      el('intDialogSub').textContent = fmtDateTime(l.conferidoEm) + ' · Conferido por ' + l.conferidoPor

      const topActs = appendText(body, 'div', '')
      topActs.className = 'hx-group'
      topActs.style.marginBottom = '12px'
      if (l.totalPacientes > 0) {
        acoesPdf(topActs, l.id, l.dataRotina)
      }

      const cqList = r.cq || []
      appendText(body, 'h4', 'Controle de Qualidade · PRO IN (' + cqList.length + ')')
      if (!cqList.length) appendText(body, 'p', 'Nenhum item de CQ neste lote.')
      else {
        const t = appendText(body, 'table', '')
        t.className = 'int-table'
        const tr0 = appendText(appendText(t, 'thead', ''), 'tr', '')
        for (const h of ['Controle', 'Exame', 'Resultado', 'CQ Bioquímica']) appendText(tr0, 'th', h)
        const tb = appendText(t, 'tbody', '')
        for (const item of cqList) {
          const tr = appendText(tb, 'tr', '')
          appendText(tr, 'td', item.identificador || '')
          appendText(tr, 'td', item.exame || '')
          appendText(tr, 'td', (item.valor || '') + (item.unidade ? ' ' + item.unidade : ''))
          appendText(tr, 'td', item.cqEnviado ? (item.cqReferencia || 'Registrado') : 'Não enviado')
        }
      }

      const pacList = r.pacientes || []
      appendText(body, 'h4', 'Resultados de Pacientes (' + pacList.length + ')')
      if (!pacList.length) appendText(body, 'p', 'Nenhum paciente neste lote.')
      else {
        for (const p of pacList) {
          const card = appendText(body, 'div', '')
          card.className = 'int-pac-card'
          appendText(card, 'strong', p.identificador || '')
          const exLine = (p.exames || []).map(e => e.exame + ': ' + e.valor + (e.unidade ? ' ' + e.unidade : '')).join('  |  ')
          appendText(card, 'p', exLine)
        }
      }

      const desc = r.descartados || []
      if (desc.length) {
        appendText(body, 'h4', 'Duplicatas descartadas na conferência (' + desc.length + ')')
        for (const d of desc) {
          appendText(body, 'small', [d.tipo, d.identificador, d.exame, d.valor, d.unidade].filter(Boolean).join(' · '))
        }
      }
    } catch (err) {
      el('intDialogError').textContent = err.message
    }
  }

  async function renderConfigTab() {
    const cur = state
    if (!cur?.maquinaId) return
    if (!cur.detalhe) await refreshMachine(false)
    const m = cur.detalhe?.maquina
    if (!m) return
    const host = el('intTabContent')
    host.replaceChildren()

    // 1. Configuração da Máquina e Porta Serial
    const cfgPanel = appendText(host, 'section', '')
    cfgPanel.className = 'hx-panel'
    appendText(cfgPanel, 'h3', 'Configuração do interfaceamento · ' + m.modeloNome)
    const form = appendText(cfgPanel, 'form', '')

    const g1 = appendText(form, 'div', '')
    g1.className = 'int-config-grid'
    const fNome = makeInput(g1, 'nome', 'Nome da Máquina', m.nome, true)
    const fLoc = makeInput(g1, 'localizacao', 'Localização da Máquina', m.localizacao, false)

    const g2 = appendText(form, 'div', '')
    g2.className = 'int-config-grid3'
    const fPorta = makeInput(g2, 'portaSerial', 'Porta serial (COM / tty)', m.portaSerial, true)
    const fBaud = makeSelect(g2, 'baudRate', 'Baud rate', ['1200','2400','4800','9600','19200','38400','57600','115200'], String(m.baudRate))
    const fData = makeSelect(g2, 'dataBits', 'Data bits', ['7','8'], String(m.dataBits))
    const fPar = makeSelect(g2, 'paridade', 'Paridade', ['EVEN','NONE','ODD'], m.paridade)
    const fStop = makeSelect(g2, 'stopBits', 'Stop bits', ['1','2'], String(m.stopBits))
    const fTime = makeInput(g2, 'timeoutBlocoMs', 'Timeout de bloco (ms)', String(m.timeoutBlocoMs), true, 'number')

    const acts = appendText(form, 'div', '')
    acts.className = 'hx-actions'
    const saveBtn = appendText(acts, 'button', 'Salvar configuração')
    saveBtn.type = 'submit'; saveBtn.className = 'hx-btn primary'

    form.onsubmit = async e => {
      e.preventDefault()
      saveBtn.disabled = true
      el('intNotice').textContent = ''
      try {
        await api(basePath() + '/maquinas/' + cur.maquinaId + '/configuracao', {
          unidade: cur.unidade,
          nome: fNome.value.trim(),
          localizacao: fLoc.value.trim(),
          portaSerial: fPorta.value.trim(),
          baudRate: Number(fBaud.value),
          dataBits: Number(fData.value),
          paridade: fPar.value,
          stopBits: Number(fStop.value),
          timeoutBlocoMs: Number(fTime.value),
          rotacionarToken: false
        })
        el('intNotice').textContent = 'Configuração salva com sucesso.'
        await refreshMachine(false)
        renderConfigTab()
      } catch (err) {
        el('intNotice').textContent = err.message
      } finally {
        saveBtn.disabled = false
      }
    }

    // 2. App Coletor Local (sempre rodando no PC conectado ao COBAS MIRA)
    const colPanel = appendText(host, 'section', '')
    colPanel.className = 'hx-panel'
    appendText(colPanel, 'h3', 'App Coletor Local (conexão contínua com o servidor)')
    appendText(colPanel, 'p', 'Baixe o coletor no computador ligado ao COBAS MIRA. Ele fica rodando continuamente, envia o TXT automaticamente para a aba Rotina e reenvia caso a internet oscile.')
    appendText(colPanel, 'small', 'Token ativo: ' + m.tokenPrefixo + (m.ultimoSinal ? ' · Último sinal: ' + fmtDateTime(m.ultimoSinal) : ''))

    if (cur.tokenRecente) {
      const tb = appendText(colPanel, 'div', '')
      tb.className = 'int-token-box'
      appendText(tb, 'strong', 'Novo token gerado (copie ou baixe o coletor já preenchido agora):')
      appendText(tb, 'code', cur.tokenRecente)
    }

    const colActs = appendText(colPanel, 'div', '')
    colActs.className = 'hx-group'
    colActs.style.marginTop = '10px'
    btn(colActs, 'Baixar App Coletor (.py)', () => downloadCollector('py', cur.tokenRecente), 'primary')
    btn(colActs, 'Baixar Inicializador Windows (.bat)', () => downloadCollector('bat', cur.tokenRecente))
    btn(colActs, 'Gerar novo token', async () => {
      try {
        const res = await api(basePath() + '/maquinas/' + cur.maquinaId + '/configuracao', {
          unidade: cur.unidade, rotacionarToken: true
        })
        cur.tokenRecente = res.token
        el('intNotice').textContent = 'Novo token gerado. Baixe novamente o App Coletor para atualizar.'
        await refreshMachine(false)
        renderConfigTab()
      } catch (err) {
        el('intNotice').textContent = err.message
      }
    })

    // 3. Envio manual / teste de TXT do COBAS MIRA
    const testPanel = appendText(host, 'section', '')
    testPanel.className = 'hx-panel'
    appendText(testPanel, 'h3', 'Enviar ou simular TXT do COBAS MIRA')
    appendText(testPanel, 'p', 'Use para testar o fluxo completo (PRO IN, pacientes, duplicatas, filtro de PRO EX e erros) ou importar um arquivo .txt manualmente.')
    const ta = appendText(testPanel, 'textarea', '')
    ta.rows = 6
    ta.className = 'int-manual-area'
    ta.placeholder = 'Cole aqui o conteúdo TXT enviado pelo COBAS MIRA…'
    const testActs = appendText(testPanel, 'div', '')
    testActs.className = 'hx-group'
    testActs.style.marginTop = '10px'
    btn(testActs, 'Enviar TXT colado', async () => {
      if (!ta.value.trim()) { el('intNotice').textContent = 'Cole o TXT antes de enviar.'; return }
      try {
        const r = await api(basePath() + '/maquinas/' + cur.maquinaId + '/ingestar', {
          unidade: cur.unidade, conteudo: ta.value, simulacao: false
        })
        ta.value = ''
        el('intNotice').textContent = r.reenvio?'TXT idêntico já recebido nesta data. Confira a rotina ou registre uma nova dosagem manualmente.':'TXT processado · ' + r.resultadosAceitos + ' resultado(s) válido(s) enviado(s) para a Rotina.'
        switchTab('rotina')
      } catch (err) { el('intNotice').textContent = err.message }
    }, 'primary')
    btn(testActs, 'Simular envio COBAS MIRA', () => ingestSimulation())
  }

  async function ingestSimulation() {
    const cur = state
    if (!cur?.maquinaId) return
    try {
      const r = await api(basePath() + '/maquinas/' + cur.maquinaId + '/ingestar', {
        unidade: cur.unidade, simulacao: true
      })
      el('intNotice').textContent = 'Simulação recebida: ' + r.resultadosAceitos +
        ' resultado(s) válido(s) · PRO EX e erros ignorados automaticamente.'
      activeTab = 'rotina'
      updateTabButtons()
      await refreshMachine(true)
      startPoll()
    } catch (err) {
      el('intNotice').textContent = err.message
    }
  }

  function makeInput(parent, name, label, value, required, type = 'text') {
    const l = appendText(parent, 'label', label)
    l.className = 'hx-field'
    const inp = appendText(l, 'input', '')
    inp.name = name; inp.type = type; inp.required = required; inp.value = value ?? ''
    return inp
  }

  function makeSelect(parent, name, label, options, value) {
    const l = appendText(parent, 'label', label)
    l.className = 'hx-field'
    const sel = appendText(l, 'select', '')
    sel.name = name
    for (const o of options) sel.add(new Option(o, o))
    sel.value = value
    return sel
  }

  // Event wiring
  el('intUnit').onchange = () => {
    if (!state) return
    state.unidade = el('intUnit').value
    loadList()
  }
  el('intReload').onclick = () => loadList()
  el('intAddMachine').onclick = () => openAddMachineModal()
  el('intBack').onclick = () => backToList()
  el('intMachineReload').onclick = () => {
    if (activeTab === 'rotina') refreshMachine(true)
    else switchTab(activeTab)
  }
  el('intDialogClose').onclick = () => el('intDialog').close()
  for (const b of document.querySelectorAll('#intTabs button')) {
    b.onclick = () => switchTab(b.dataset.intTab)
  }

  return {open, reset}
})()

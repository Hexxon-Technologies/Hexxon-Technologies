'use strict'

// Painel real de Interfaceamento (Estações COM5 / TXT Print Cobas + Fila persistida em PostgreSQL).
function interfaceamentoReal(host, vinculoId) {
  host.replaceChildren()
  host.className = 'mi-real'

  const basePath = `contextos/${vinculoId}/produtos/labs/interfaceamento`
  let state = null
  let selectedUnit = ''
  let selectedStation = ''
  let selectedDate = ''
  let filtro = 'Todas'
  let busca = ''
  let selectedFichaId = ''
  let lastTokenBox = null
  let busy = false

  const el = (parent, tag, text = '', cls = '') => {
    const n = document.createElement(tag)
    if (cls) n.className = cls
    n.textContent = text
    parent.append(n)
    return n
  }
  const btn = (parent, label, fn, cls = '') => {
    const b = el(parent, 'button', label, cls)
    b.type = 'button'
    b.onclick = fn
    return b
  }
  const disclosure = (parent, title) => {
    const d = el(parent, 'details')
    el(d, 'summary', title)
    return d
  }

  const STATUS_LABEL = {
    pendente: 'A conferir',
    incompleta: 'Incompleta',
    ambigua: 'Ambígua',
    repeticao: 'Repetição',
    conferida: 'Conferida',
    lancada: 'Lançada',
    divergente: 'Divergente'
  }
  const ESTACAO_ESTADO = {
    listening: 'COM5 conectada',
    txt_watch: 'Monitorando TXT',
    connecting: 'Conectando COM5…',
    retrying: 'Reconectando…',
    paused: 'Pausada',
    error: 'Erro na estação',
    revogada: 'Revogada',
    sem_sinal: 'Sem sinal'
  }
  const MODO_LABEL = { ensaio: 'Ensaio', somente_leitura: 'Somente leitura', operacao: 'Operação' }

  const notice = el(host, 'p', '', 'mi-error')
  notice.setAttribute('role', 'alert')
  const tokenSlot = el(host, 'div')
  const toolbar = el(host, 'div', '', 'mi-real-bar')
  const stationsBox = el(host, 'div', '', 'mi-stations')
  const stationActions = el(host, 'div', '', 'mi-real-actions')
  const queueHost = el(host, 'div')

  function showError(err) {
    notice.textContent = typeof err === 'string' ? err : (err?.message || 'Não foi possível concluir.')
  }
  function clearError() {
    notice.textContent = ''
  }

  function renderTokenBanner() {
    tokenSlot.replaceChildren()
    if (!lastTokenBox) return
    const card = el(tokenSlot, 'div', '', 'mi-token-box')
    el(card, 'strong', `Token único da estação "${lastTokenBox.nome}" (exibido uma única vez)`)
    el(card, 'p', 'Copie este token e cole no agente local da estação Windows (COM5 / Print Cobas). Ele não pode ser recuperado depois; se perder, gere um novo com "Rotacionar token".')
    const pre = el(card, 'pre', lastTokenBox.token)
    pre.tabIndex = 0
    const cmd = `Iniciar-Estacao.bat --url ${location.origin} --token ${lastTokenBox.token} --transporte ${lastTokenBox.transporte} --porta-serial ${lastTokenBox.portaSerial}`
    el(card, 'small', 'Comando rápido na estação Windows:')
    el(card, 'pre', cmd)
    const actions = el(card, 'div', '', 'mi-tabs')
    btn(actions, 'Copiar token', async () => {
      try { await navigator.clipboard.writeText(lastTokenBox.token) } catch {}
    }, 'primary')
    btn(actions, 'Fechar aviso do token', () => { lastTokenBox = null; renderTokenBanner() })
  }

  async function load() {
    clearError()
    const qs = new URLSearchParams()
    if (selectedUnit) qs.set('unidade', selectedUnit)
    if (selectedStation) qs.set('estacao', selectedStation)
    if (selectedDate) qs.set('data', selectedDate)
    try {
      state = await api(`${basePath}/resumo${qs.toString() ? '?' + qs.toString() : ''}`)
      selectedUnit = state.unidade || ''
      selectedStation = state.estacaoSelecionada || ''
      selectedDate = state.sessaoDia || ''
      render()
    } catch (err) {
      showError(err)
    }
  }

  function openNewStationForm() {
    const existing = host.querySelector('.mi-new-station')
    if (existing) { existing.remove(); return }
    const box = el(host, 'form', '', 'mi-detail mi-new-station')
    host.insertBefore(box, stationsBox)
    el(box, 'h3', 'Cadastrar estação de interfaceamento (COBAS MIRA)')
    const grid = el(box, 'div', '', 'mi-form-grid')
    const field = (label, tag, attrs = {}) => {
      const l = el(grid, 'label', label)
      const i = el(l, tag)
      Object.assign(i, attrs)
      return i
    }
    const nome = field('Nome da estação', 'input', { required: true, placeholder: 'Ex.: COBAS MIRA · Bancada Bioquímica', value: 'COBAS MIRA · Bancada' })
    const patrimonio = field('Patrimônio (opcional)', 'input', { placeholder: 'Ex.: BIO-MIRA-01' })
    const modo = field('Modo', 'select')
    for (const [k, v] of Object.entries(MODO_LABEL)) modo.add(new Option(v, k))
    const transporte = field('Transporte na estação', 'select')
    transporte.add(new Option('COM5 direta (Bluetooth/Serial)', 'com5'))
    transporte.add(new Option('Monitorar TXT do Print Cobas', 'txt_fechado'))
    const porta = field('Porta serial', 'input', { value: 'COM5', placeholder: 'COM5 ou /dev/cu.PRINTCOBAS' })
    const txtPath = field('Arquivo TXT do Print Cobas', 'input', { value: 'C:\\PrintCobas.Txt' })
    const actions = el(box, 'div', '', 'mi-tabs')
    const submit = el(actions, 'button', 'Cadastrar e gerar token', 'primary')
    submit.type = 'submit'
    btn(actions, 'Cancelar', () => box.remove())

    box.onsubmit = async ev => {
      ev.preventDefault()
      if (busy) return
      busy = true
      clearError()
      try {
        const created = await api(`${basePath}/estacoes`, {
          unidade: selectedUnit || null,
          nome: nome.value,
          modelo: 'COBAS MIRA',
          patrimonio: patrimonio.value,
          modo: modo.value,
          transporte: transporte.value,
          portaSerial: porta.value,
          baud: 9600, bits: 8, parity: 'N', stops: 1.0, flow: 'none',
          caminhoTxt: txtPath.value
        })
        lastTokenBox = created
        selectedStation = created.id
        box.remove()
        renderTokenBanner()
        await load()
      } catch (err) {
        showError(err)
      } finally {
        busy = false
      }
    }
  }

  function render() {
    renderTokenBanner()
    toolbar.replaceChildren()
    const uLabel = el(toolbar, 'label', 'Unidade')
    const uSel = el(uLabel, 'select')
    for (const u of state.unidades || []) uSel.add(new Option(u.nome, u.id))
    uSel.value = selectedUnit
    uSel.onchange = () => { selectedUnit = uSel.value; selectedStation = ''; load() }

    const dLabel = el(toolbar, 'label', 'Sessão')
    const dInp = el(dLabel, 'input')
    dInp.type = 'date'
    dInp.value = selectedDate
    dInp.onchange = () => { selectedDate = dInp.value; load() }

    const barBtns = el(toolbar, 'div', '', 'mi-tabs')
    btn(barBtns, 'Atualizar fila', () => load())
    if (state.podeGerirEstacao) {
      btn(barBtns, '+ Nova estação', openNewStationForm, 'primary')
    }

    stationsBox.replaceChildren()
    stationActions.replaceChildren()
    queueHost.replaceChildren()

    if (!state.estacoes || !state.estacoes.length) {
      const empty = el(stationsBox, 'div', '', 'mi-detail')
      el(empty, 'h3', 'Nenhuma estação cadastrada nesta unidade')
      el(empty, 'p', 'Cadastre a estação do COBAS MIRA para gerar o token de autenticação do coletor Windows (COM5 direta ou monitoramento do TXT do Print Cobas).')
      if (state.podeGerirEstacao) btn(empty, '+ Cadastrar primeira estação COBAS MIRA', openNewStationForm, 'primary')
      return
    }

    let currentStation = state.estacoes.find(e => e.id === selectedStation) || state.estacoes[0]
    selectedStation = currentStation.id

    for (const est of state.estacoes) {
      const card = btn(stationsBox, '', () => { selectedStation = est.id; selectedFichaId = ''; load() }, 'mi-station-card')
      card.setAttribute('aria-pressed', String(est.id === currentStation.id))
      card.dataset.stationId = est.id
      const head = el(card, 'div', '', 'mi-top')
      el(head, 'strong', est.nome)
      const stLabel = !est.ativa ? 'Revogada' : (ESTACAO_ESTADO[est.estadoEstacao] || est.estadoEstacao)
      el(head, 'span', stLabel, 'mi-state' + (['listening', 'txt_watch'].includes(est.estadoEstacao) && est.ativa ? ' ok' : ''))
      const trInfo = est.transporte === 'txt_fechado' ? `TXT · ${est.caminhoTxt}` : `${est.portaSerial} · 9600 8N1`
      el(card, 'small', `${est.modelo}${est.patrimonio ? ' · ' + est.patrimonio : ''} · ${MODO_LABEL[est.modo] || est.modo} · ${trInfo}`)
      const sinal = est.ultimoSinalEm ? `Último sinal: ${new Date(est.ultimoSinalEm).toLocaleString('pt-BR')}` : 'Aguardando primeiro sinal do agente'
      const bytes = est.detalheEstacao?.bytesTotal != null ? ` · ${est.detalheEstacao.bytesTotal} bytes` : ''
      el(card, 'small', `${est.pendentes} pendentes de ${est.totalFichas} fichas · ${sinal}${bytes}`)
    }

    // Ações da estação selecionada
    const actHead = el(stationActions, 'div', '', 'mi-tabs')
    if (state.podeConferir && currentStation.ativa) {
      const upLabel = el(actHead, 'label', 'Importar TXT fechado…', 'mi-file-btn')
      const upInp = el(upLabel, 'input')
      upInp.type = 'file'
      upInp.accept = '.txt'
      upInp.onchange = async () => {
        const f = upInp.files[0]
        if (!f) return
        clearError()
        try {
          const text = await f.text()
          await api(`${basePath}/estacoes/${currentStation.id}/importar-txt`, {
            nomeArquivo: f.name,
            rodada: 'R1',
            sessaoDia: selectedDate,
            brutoTexto: text
          })
          await load()
        } catch (err) {
          showError(err)
        }
        upInp.value = ''
      }
    }
    btn(actHead, 'Baixar TXT bruto', async () => {
      try {
        const blob = await api(`${basePath}/estacoes/${currentStation.id}/txt?data=${encodeURIComponent(selectedDate)}`, undefined, true)
        const a = document.createElement('a')
        a.href = URL.createObjectURL(blob)
        a.download = `COBAS-MIRA-${selectedDate || 'hoje'}.txt`
        a.click()
        setTimeout(() => URL.revokeObjectURL(a.href), 1000)
      } catch (err) { showError(err) }
    })
    if (state.podeGerirEstacao && currentStation.ativa) {
      btn(actHead, 'Rotacionar token', async () => {
        clearError()
        try {
          lastTokenBox = await api(`${basePath}/estacoes/${currentStation.id}/rotacionar`, {})
          renderTokenBanner()
          await load()
        } catch (err) { showError(err) }
      })
      btn(actHead, 'Revogar estação', async () => {
        clearError()
        try {
          await api(`${basePath}/estacoes/${currentStation.id}/revogar`, {})
          await load()
        } catch (err) { showError(err) }
      })
    }

    // Mapa de exames retrátil
    const mapBox = disclosure(stationActions, `Mapa de exames aprovados (${(state.mapas || []).filter(m => m.ativo).length} ativos)`)
    const mapList = el(mapBox, 'div', '', 'mi-map-list')
    for (const m of state.mapas || []) {
      const row = el(mapList, 'div', '', 'mi-map-row')
      el(row, 'span', `${m.codigoEquipamento} → ${m.exameDestino} (${m.unidadeEsperada})${m.ativo ? '' : ' · INATIVO'}`)
      if (state.podeGerirEstacao) {
        btn(row, m.ativo ? 'Desativar' : 'Ativar', async () => {
          try {
            await api(`${basePath}/estacoes/${currentStation.id}/mapas`, {
              codigoEquipamento: m.codigoEquipamento,
              exameDestino: m.exameDestino,
              unidadeEsperada: m.unidadeEsperada,
              casasDecimais: m.casasDecimais,
              flagsAdmitidas: m.flagsAdmitidas,
              ativo: !m.ativo
            })
            await load()
          } catch (err) { showError(err) }
        })
      }
    }
    if (state.podeGerirEstacao) {
      const mf = el(mapBox, 'form', '', 'mi-form-grid')
      const cIn = el(el(mf, 'label', 'Código COBAS'), 'input')
      cIn.required = true; cIn.placeholder = 'Ex.: GLIC'
      const dIn = el(el(mf, 'label', 'Exame destino'), 'input')
      dIn.required = true; dIn.placeholder = 'Ex.: Glicose'
      const uIn = el(el(mf, 'label', 'Unidade'), 'input')
      uIn.required = true; uIn.placeholder = 'Ex.: mg/dl'
      const sBtn = el(mf, 'button', 'Salvar no mapa', 'primary')
      sBtn.type = 'submit'
      mf.onsubmit = async ev => {
        ev.preventDefault()
        try {
          await api(`${basePath}/estacoes/${currentStation.id}/mapas`, {
            codigoEquipamento: cIn.value, exameDestino: dIn.value, unidadeEsperada: uIn.value, ativo: true
          })
          await load()
        } catch (err) { showError(err) }
      }
    }

    renderQueue(currentStation)
  }

  function renderQueue(currentStation) {
    queueHost.replaceChildren()
    const all = state.fichas || []
    const top = el(queueHost, 'div', '', 'mi-top')
    const prontas = all.filter(f => f.status === 'conferida' || f.status === 'lancada').length
    el(top, 'strong', `Fila real · ${prontas} de ${all.length} fichas conferidas/lançadas`)
    el(top, 'small', `${currentStation.nome} · Sessão ${selectedDate} · Token ${currentStation.tokenPrefixo}`)

    const filtros = {
      'Todas': () => true,
      'Pendentes': f => !['conferida', 'lancada'].includes(f.status),
      'Ambíguas': f => f.status === 'ambigua' || f.ambigua,
      'Repetições': f => f.status === 'repeticao',
      'Incompletas': f => f.status === 'incompleta' || f.incompleta,
      'Conferidas': f => f.status === 'conferida',
      'Lançadas': f => f.status === 'lancada',
      'Divergentes': f => f.status === 'divergente'
    }
    const tabs = el(queueHost, 'div', '', 'mi-tabs')
    for (const [k, fn] of Object.entries(filtros)) {
      const b = btn(tabs, `${k} ${all.filter(fn).length}`, () => { filtro = k; renderQueue(currentStation) })
      b.setAttribute('aria-pressed', String(k === filtro))
    }

    const search = el(queueHost, 'input')
    search.type = 'search'
    search.value = busca
    search.placeholder = 'Buscar por posição, sufixo, exame, código completo ou atendimento'
    search.oninput = () => { busca = search.value.toLowerCase().trim(); renderQueue(currentStation) }

    const rows = all.filter(f => filtros[filtro](f) &&
      [f.posicao, f.sufixo, f.codigoCompleto, f.atendimento, f.amostra,
        ...(f.medicoes || []).map(m => m.codigo + ' ' + m.valorLiteral)].join(' ').toLowerCase().includes(busca))

    const layout = el(queueHost, 'div', '', 'mi-layout')
    const lista = el(layout, 'div', '', 'mi-list')
    const detail = el(layout, 'div', '', 'mi-detail')
    const current = rows.find(f => f.id === selectedFichaId) || rows[0]
    selectedFichaId = current?.id || ''

    if (!rows.length) {
      el(lista, 'p', 'Nenhuma ficha nesta seleção. Envie leituras pela COM5/TXT ou importe um arquivo fechado acima.')
    } else {
      for (const f of rows) {
        const b = btn(lista, '', () => { selectedFichaId = f.id; renderQueue(currentStation) })
        b.dataset.realFicha = f.id
        b.setAttribute('aria-pressed', String(f === current))
        el(b, 'strong', `Pos. ${f.posicao} · ${f.sufixo}${f.codigoCompleto ? ' (' + f.codigoCompleto + ')' : ''}`)
        el(b, 'span', STATUS_LABEL[f.status] || f.status, 'mi-state')
      }
    }

    if (current) renderFichaDetail(detail, current)
    else el(detail, 'p', 'Selecione uma ficha para inspecionar a impressão original e registrar a conferência.')

    // Controles / Calibrações separados
    const ctrls = state.controles || []
    const ctrlBox = disclosure(queueHost, `Controles e Calibração/CQ separados (${ctrls.length})`)
    if (!ctrls.length) el(ctrlBox, 'p', 'Nenhum bloco de controle ou calibração nesta sessão.')
    for (const c of ctrls) {
      const d = disclosure(ctrlBox, `${c.categoria.toUpperCase()} · Pos. ${c.posicao} · ${c.sufixo}`)
      el(d, 'p', c.motivoRetencao || 'Preservado fora da fila de pacientes.')
      for (const m of c.medicoes || []) el(d, 'pre', m.brutoBloco)
    }

    // Eventos e recibos
    const evs = state.eventos || []
    const evBox = disclosure(queueHost, `Eventos recebidos e recibos (${evs.length})`)
    if (!evs.length) el(evBox, 'p', 'Nenhum evento sincronizado nesta sessão.')
    for (const e of evs) {
      el(evBox, 'p', `${e.origem} · Evento ${e.eventoExternoId.slice(0, 14)} · Recibo ${e.reciboId.slice(0, 8)} · ${e.brutoBytes} bytes · ${e.conflito ? 'CONFLITO' : 'OK'} · ${new Date(e.recebidoEm).toLocaleString('pt-BR')}`)
    }
  }

  function renderFichaDetail(detail, f) {
    const head = el(detail, 'div', '', 'mi-top')
    const cods = [...new Set((f.medicoes || []).map(m => m.codigo))].join(', ')
    el(head, 'h3', `Posição ${f.posicao} · Sufixo ${f.sufixo} · ${cods || 'Sem exame'}`)
    el(head, 'span', STATUS_LABEL[f.status] || f.status, 'mi-state')
    if (f.motivoRetencao) el(detail, 'p', f.motivoRetencao)
    el(detail, 'small', `Rodada ${f.rodada} · Revisão ${f.revisao}`)

    const orig = disclosure(detail, `Ver impressão original (${(f.medicoes || []).length})`)
    const seenRaw = new Set()
    for (const m of f.medicoes || []) {
      if (!seenRaw.has(m.brutoBloco)) {
        seenRaw.add(m.brutoBloco)
        el(orig, 'pre', m.brutoBloco)
      }
    }

    const msg = el(detail, 'p', '', 'mi-error')
    msg.setAttribute('role', 'alert')

    if (f.incompleta || f.status === 'incompleta') {
      el(detail, 'p', 'Impressão parcial ou incompleta. A ficha permanece retida para conferência na bancada.')
    } else if (f.status === 'conferida' || f.status === 'lancada') {
      const escolhida = (f.medicoes || []).find(m => m.id === f.medicaoEscolhidaId)
      const valTxt = escolhida ? [escolhida.codigo, escolhida.comparador, escolhida.valorLiteral, escolhida.unidade, escolhida.flag].filter(Boolean).join(' ') : ''
      el(detail, 'strong', `Pedido ${f.codigoCompleto} · ${f.atendimento} · ${f.amostra}${valTxt ? ' → ' + valTxt : ''}`)
      if (f.status === 'lancada') {
        el(detail, 'p', `Lançado no CompuLab · Protocolo: ${f.lancamentoProtocolo}${f.lancamentoObs ? ' · ' + f.lancamentoObs : ''}`)
      }
      if (state.podeConferir) {
        if (f.status === 'conferida') {
          const lForm = el(detail, 'form', '', 'mi-form')
          el(lForm, 'strong', 'Lançamento assistido no CompuLab')
          const pIn = el(el(lForm, 'label', 'Protocolo / confirmação CompuLab'), 'input')
          pIn.required = true; pIn.placeholder = 'Ex.: COMP-2026-001'
          const oIn = el(el(lForm, 'label', 'Observação (opcional)'), 'input')
          oIn.placeholder = 'Conferido no destino'
          const lBtns = el(lForm, 'div', '', 'mi-tabs')
          const okBtn = el(lBtns, 'button', 'Confirmar lançamento no CompuLab', 'primary')
          okBtn.type = 'submit'
          btn(lBtns, 'Copiar resumo', async () => {
            try { await navigator.clipboard.writeText(`${f.codigoCompleto} | ${f.atendimento} | ${f.amostra} | ${valTxt}`) } catch {}
          })
          btn(lBtns, 'Reabrir conferência', async () => {
            try {
              await api(`${basePath}/fichas/${f.id}/reabrir`, { revisao: f.revisao, motivo: 'Reaberta para nova conferência' })
              await load()
            } catch (err) { msg.textContent = err.message }
          })
          lForm.onsubmit = async ev => {
            ev.preventDefault()
            try {
              await api(`${basePath}/fichas/${f.id}/lancar`, {
                revisao: f.revisao, acao: 'lancar', protocolo: pIn.value, observacao: oIn.value
              })
              await load()
            } catch (err) { msg.textContent = err.message }
          }
        }
        const divBox = disclosure(detail, 'Sinalizar divergência no CompuLab')
        const df = el(divBox, 'form', '', 'mi-form')
        const dObs = el(el(df, 'label', 'Motivo da divergência'), 'input')
        dObs.required = true; dObs.placeholder = 'Ex.: Valor divergente ou paciente incorreto no CompuLab'
        const dSub = el(df, 'button', 'Registrar divergência')
        dSub.type = 'submit'
        df.onsubmit = async ev => {
          ev.preventDefault()
          try {
            await api(`${basePath}/fichas/${f.id}/lancar`, {
              revisao: f.revisao, acao: 'divergencia', protocolo: '', observacao: dObs.value
            })
            await load()
          } catch (err) { msg.textContent = err.message }
        }
      }
    } else if (f.status === 'divergente') {
      el(detail, 'p', `Divergência registrada: ${f.lancamentoObs}`)
      if (state.podeConferir) {
        btn(detail, 'Reabrir para nova conferência', async () => {
          try {
            await api(`${basePath}/fichas/${f.id}/reabrir`, { revisao: f.revisao, motivo: 'Reaberta após divergência' })
            await load()
          } catch (err) { msg.textContent = err.message }
        }, 'primary')
      }
    } else if (state.podeConferir) {
      const form = el(detail, 'form', '', 'mi-form')
      const group = el(form, 'fieldset')
      el(group, 'legend', 'Medição literal do equipamento')
      for (const [i, m] of (f.medicoes || []).entries()) {
        const l = el(group, 'label')
        const r = el(l, 'input')
        r.type = 'radio'; r.name = 'medicaoId'; r.value = m.id; r.required = true
        r.checked = f.medicoes.length === 1
        const txt = [m.codigo, m.comparador, m.valorLiteral, m.unidade, m.flag, m.carimboMaquina ? `(${m.carimboMaquina})` : ''].filter(Boolean).join(' ')
        el(l, 'span', `Leitura ${i + 1} · ${txt}`)
      }
      const codIn = el(el(form, 'label', `Código completo (deve terminar em ${f.sufixo})`), 'input')
      codIn.required = true; codIn.placeholder = `Ex.: 206${f.sufixo}`
      const atIn = el(el(form, 'label', 'Atendimento'), 'input')
      atIn.required = true; atIn.placeholder = 'Ex.: AT-2026-001'
      const amIn = el(el(form, 'label', 'Amostra'), 'input')
      amIn.required = true; amIn.placeholder = 'Ex.: AM-001'
      const check = el(form, 'label', '', 'mi-check')
      const confirm = el(check, 'input')
      confirm.type = 'checkbox'; confirm.required = true
      el(check, 'span', 'Conferi posição, etiqueta completa, atendimento, amostra e exame.')
      const save = el(form, 'button', 'Registrar conferência', 'primary')
      save.type = 'submit'
      form.onsubmit = async ev => {
        ev.preventDefault()
        msg.textContent = ''
        try {
          await api(`${basePath}/fichas/${f.id}/conferir`, {
            revisao: f.revisao,
            medicaoId: form.elements.medicaoId.value,
            codigoCompleto: codIn.value,
            atendimento: atIn.value,
            amostra: amIn.value,
            confirmado: confirm.checked,
            observacao: ''
          })
          await load()
        } catch (err) {
          msg.textContent = err.message
        }
      }
    }

    if (f.decisoes && f.decisoes.length) {
      const hist = disclosure(detail, `Histórico auditado (${f.decisoes.length})`)
      for (const h of f.decisoes) {
        el(hist, 'strong', `${h.acao.toUpperCase()}${h.codigoCompleto ? ' · ' + h.codigoCompleto : ''}${h.valorLiteral ? ' · ' + h.valorLiteral : ''}${h.protocolo ? ' · ' + h.protocolo : ''}`)
        el(hist, 'small', `${new Date(h.instante).toLocaleString('pt-BR')} · ${h.autorEmail} · rev. ${h.revisao}${h.observacao ? ' · ' + h.observacao : ''}`)
      }
    }
  }

  load()
}

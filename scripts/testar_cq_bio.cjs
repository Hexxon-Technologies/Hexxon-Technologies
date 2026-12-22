// Ensaio visual isolado. Usa os componentes reais do portal com respostas fictícias.
const assert=require('node:assert/strict')
const fs=require('node:fs')
const path=require('node:path')
const {chromium}=require('playwright')
const root=path.resolve(__dirname,'../apps/admin-api/src/main/resources/static')
async function run(){
  const browser=await chromium.launch({channel:'chrome',headless:true})
  try {
    for(const width of [1440,320]){
      const page=await browser.newPage({viewport:{width,height:950}})
      page.setDefaultTimeout(3000)
      const errors=[]
      page.on('pageerror',err=>errors.push(err.message))
      await page.route('**/*',route=>route.abort())
      const html=fs.readFileSync(path.join(root,'portal/index.html'),'utf8')
      await page.setContent(html.replace(/<script[^>]*><\/script>|<link[^>]*>/g,''))
      for(const name of ['hexxon.css','painel.css','portal/portal.css','portal/cq-bio.css']){
        await page.addStyleTag({content:fs.readFileSync(path.join(root,name),'utf8').replace(/@import[^;]+;/g,'')})
      }
      await page.evaluate(()=>{
        window.byId=id=>document.getElementById(id)
        window.localDate=v=>v.split('-').reverse().join('/')
        window.labsPath=()=>'/'
        window.labsViews={qualidade:'Controle de qualidade'}
        window.nativeFailure=e=>{throw e}
        const m=byId('nativeWork'), tabs=byId('cqTabs'), crumb=byId('crumb')
        document.body.replaceChildren(m,crumb,byId('cqNav'))
        document.body.dataset.hxTheme='bio'
        m.hidden=false
        m.style='max-width:1100px;margin:0 auto;padding:16px'
        byId('nativeUnit').add(new Option('Laboratório de ensaio','1'))
        const day='2026-12-22'
        const materiais=['A','B'].map((id,i)=>({id,nome:'Controle '+id,lote:'BIOQ 10'+i,fabricante:'Teste',validade:'2030-09-30',inicio:day,canal:i+1}))
        const refs=materiais.map(m=>({id:m.id,area:'bioquimica',inicio:day,nome:'Glicose',nivel:m.nome,modo:'desvio',ativo:true,
          materialId:m.id,exameId:'e',medida:'mg/dL',alvo:100,dp:5,lote:m.lote}))
        refs.push({...refs[0],id:'old',nome:'Anterior',inicio:'2026-01-01',fim:'2026-12-21'},
          {...refs[0],id:'legacy',nome:'Legado',materialId:null,inicio:'2025-01-01',fim:'2025-12-31'})
        materiais.push({...materiais[0],id:'C',lote:'ENCERRADO',inicio:'2026-01-01',fim:'2026-10-01'})
        const history=[{referencia:'A',atual:{id:'teste',data:day,valor:120,cvLimite:5,revisao:1},sinais:['1-2s','1-3s']}]
        window.api=async(url,body)=>{
          if(body) {window.saved=body; return {}}
          return {materiais:{materiais,maquinas:[{id:'m',nome:'COBAS MIRA'}],codigos:[{exame:'e',maquina:'m',codigo:'GLIC',inicio:day},{exame:'e',maquina:'m',codigo:'ANT',inicio:'2026-01-01',fim:'2026-12-21'}],acoes:[]},
            exames:[{id:'e',nome:'Glicose',medida:'mg/dL',ativo:true}],referencias:refs,historico:history,
            registros:{resultados:[{...history[0],historico:[],z:4}]}}[url.split('?')[0].split('/').at(-1)]
        }
      })
      for(const name of ['qualidade.js','cq-bio.js']) await page.addScriptTag({path:path.join(root,'portal',name)})
      await page.evaluate(()=>openCQ({hoje:'2026-12-22',unidade:'1',acoesCQ:['registrar_cq','corrigir_cq']}))
      const click=label=>page.getByRole('button',{name:label,exact:true}).first().click()
      await page.locator('span.hx-tag').filter({hasText:'Violação'}).waitFor()
      assert.equal(await page.locator('#cqTabs button:visible').count(),2)
      assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
      if(process.env.HX_CQ_FOTOS) await page.screenshot({path:path.join(process.env.HX_CQ_FOTOS,'rotina-'+width+'.png'),fullPage:true})
      await click('Ver regra')
      await page.getByText(/Um ponto ultrapassou 3 DP/).waitFor()
      await click('Fechar')
      await click('Gráfico')
      await page.locator('dialog.cqb svg').waitFor()
      await page.locator('select[name=modo]').selectOption('comparar')
      await click('Fechar')
      await click('Registrar')
      assert.equal(await page.locator('dialog.cqb select[name=referencia]').inputValue(),'B')
      await click('Cancelar')
      await click('Materiais e referências')
      const tab=name=>page.getByRole('tab',{name,exact:true})
      const panel=page.getByRole('tabpanel')
      async function verifyTab(name,id) {
        await page.getByRole('tab',{name,selected:true,exact:true}).waitFor()
        assert.equal(await panel.count(),1)
        assert(await page.getByRole('tab').evaluateAll(tabs=>tabs.length===3 && tabs.every(t=>t.scrollWidth<=t.clientWidth && t.offsetHeight<50)))
        assert.equal(await page.locator('#cqContent details').count(),0)
        assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
        if(process.env.HX_CQ_FOTOS) await page.screenshot({path:path.join(process.env.HX_CQ_FOTOS,id+'-'+width+'.png'),fullPage:true})
      }
      await verifyTab('Exames','exames')
      assert.match(await panel.innerText(),/GLIC/)
      await panel.locator('input[type=search]').fill('gli')
      await click('Novo exame')
      await page.locator('input[name=nome]').fill('Glicose 2')
      await page.locator('input[name=nomeExameMaquina]').fill('GLI2')
      await page.locator('input[name=medida]').fill('mg/dL')
      await click('Salvar')
      assert.equal(await page.evaluate(()=>saved.nomeExameMaquina),'GLI2')
      await tab('Referências').click()
      await verifyTab('Referências','referencias')
      assert.equal(await panel.locator('tbody tr').count(),2)
      assert.doesNotMatch(await panel.innerText(),/Anterior|Legado|ENCERRADO/)
      await click('Adicionar exame')
      await click('Cancelar')
      await click('Alterar parâmetros')
      await click('Cancelar')
      await click('Novo material')
      await page.locator('dialog.cqb select[name=canal]').selectOption('2')
      await click('Cancelar')
      await tab('Referências').press('ArrowRight')
      await verifyTab('Histórico','historico')
      for(const value of ['Anterior','Legado','ENCERRADO','ANT']) assert((await panel.innerText()).includes(value))
      await tab('Histórico').press('Home')
      assert.equal(await panel.locator('input[type=search]').inputValue(),'gli')
      await tab('Referências').click()
      await page.evaluate(()=>cqLoad())
      await verifyTab('Referências','referencias')
      await click('Medições')
      await page.locator('span.hx-tag').filter({hasText:'Violação'}).waitFor()
      assert.deepEqual(errors,[])
      console.log('OK',width)
      await page.close()
    }
  } finally {await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})

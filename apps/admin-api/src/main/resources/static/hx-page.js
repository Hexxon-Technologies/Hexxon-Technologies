'use strict'

const hxNormalize = text => text.trim().toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g,'')

// A seleção usa identificadores estáveis e atravessa páginas da mesma consulta.
class HxPage {
  constructor(rows,size=5,searchText=row=>Object.values(row).join(' ')){
    this.searchText=searchText
    this.rows=rows
    this.size=size
    this.selected=new Set()
    this.query=''
    this.key='id'
    this.direction=-1
    this.page=1
  }
  search(query){
    this.query=query
    this.page=1
    this.selected.clear()
  }
  sort(key){
    this.direction=this.key===key?-this.direction:1
    this.key=key
    this.page=1
  }
  view(){
    const term=hxNormalize(this.query)
    const rows=this.rows.filter(row=>hxNormalize(this.searchText(row)).includes(term))
    rows.sort((a,b)=>this.direction*String(a[this.key]).localeCompare(String(b[this.key]),'pt-BR',{numeric:true}))
    const pages=Math.max(1,Math.ceil(rows.length/this.size))
    this.page=Math.min(pages,Math.max(this.page,1))
    return {rows:rows.slice((this.page-1)*this.size,this.page*this.size),pages,total:rows.length}
  }
}

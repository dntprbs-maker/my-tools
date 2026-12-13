async function sync({read, page, append, accountId, since='2026-12-02'}) {
 const before=await read()
 if(before[0].join('|')!=='은행 거래ID|계좌 구분|거래일시|거래처·적요|입금액|출금액|거래 후 잔액|원본 분류|출처') throw Error('원본 구조 확인 필요')
 const ids=new Set(before.slice(1).map(r=>String(r[0])))
 const tx=new Map(), seen=new Set()
 let cursor, batch
 do {
   if(seen.has(cursor)) throw Error('커서 반복')
   seen.add(cursor)
   batch=await page({accountId,startDate:since,size:100,cursor})
   for(const t of batch.content){
     if(t.accountId!==accountId || !t.transactionId || !t.transactionAt || ![t.inAmount,t.outAmount,t.afterBalance].every(Number.isFinite)) throw Error('원본 오류')
     const key=String(t.transactionId)
     const row=[key,'신한은행 법인',t.transactionAt,t.transactionDescription||t.transactionName||'',t.inAmount,t.outAmount,t.afterBalance]
     const rec=tx.get(key)||{row,labels:new Set()}
     if(JSON.stringify(rec.row)!==JSON.stringify(row)) throw Error('동일 ID 거래 불일치')
     rec.labels.add(t.category||(t.inAmount?'계정 없는 입금':'계정 없는 출금'))
     tx.set(key,rec)
   }
   cursor=batch.nextCursor
   if(batch.hasNext&&!cursor) throw Error('커서 누락')
 }while(batch.hasNext)
 if(tx.size!==batch.totalElements) throw Error('거래 수 불일치')
 const rows=[...tx.values()].filter(x=>!ids.has(x.row[0])).map(x=>[...x.row,[...x.labels].join(' / '),'클로브 신한은행 수집분']).sort((a,b)=>a[2].localeCompare(b[2])||Number(a[0])-Number(b[0]))
 if(rows.length){
   if(JSON.stringify(await read())!==JSON.stringify(before)) throw Error('동시 변경')
   await append(rows)
 }
 const after=await read()
 if(after.length!==before.length+rows.length||JSON.stringify(after.slice(0,before.length))!==JSON.stringify(before)) throw Error('기존 행 또는 건수 확인 필요')
 for(const [id,{row}] of tx){
   const hits=after.filter(r=>String(r[0])===id)
   if(hits.length!==1||row.some((v,i)=>typeof v==='number'?Number(String(hits[0][i]).replaceAll(',',''))!==v:hits[0][i]!==v)) throw Error('저장값 확인 필요 '+id)
 }
 return rows
}
async function run(tools,spreadsheet_id,companyId,accountId){
 const read=async()=> (await tools.mcp__codex_apps__google_drive_get_spreadsheet_range({spreadsheet_id,range:"'통장 원본'!A1:I",sheet_name:null})).structuredContent.values
 const page=async input=>{
   const r=await tools.mcp__clobe__get_labeled_transactions({input:{companyId,...input}})
   return r.structuredContent||JSON.parse(r.content[0].text)
 }
 const append=async rows=>{
 const r=await tools.mcp__codex_apps__google_drive_batch_update_spreadsheet({spreadsheet_id,requests:[{appendCells:{sheetId:261203574,fields:"userEnteredValue",rows:rows.map(row=>({values:row.map(v=>({userEnteredValue:typeof v==="number"?{numberValue:v}:{stringValue:v}}))}))}}]})
 if(r.isError)throw Error(r.content[0].text.slice(0,180))
}
 const rows=await sync({read,page,append,accountId})
 return {added:rows.length,deposits:rows.filter(r=>r[4]).length,withdrawals:rows.filter(r=>r[5]).length}
}
module.exports={run,sync}

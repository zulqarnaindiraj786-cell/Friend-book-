import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFileSync } from 'node:fs';
import { createWorker } from '../../worker.js';

const migration=name=>readFileSync(new URL(`../migrations/${name}`,import.meta.url),'utf8');

test('friend request inbox and outbox queries seek the participant/status composite indexes',async t=>{
  const sql=new DatabaseSync(':memory:');t.after(()=>sql.close());
  for(const name of ['0011_additive_app_documents.sql','0014_additive_firestore_documents.sql','0049_friend_request_status_indexes.sql'])sql.exec(migration(name));
  const insert=sql.prepare('INSERT INTO friendbook_cf_firestore_documents VALUES(?,?,?,?,?,?,?,?)');
  for(let i=0;i<500;i++){
    const from=`u${i}`,to=`v${i}`;
    insert.run(`friend_requests/r${i}`,'friend_requests','friend_requests',`r${i}`,from,
      JSON.stringify({fromUid:from,toUid:to,status:i%2?'pending':'accepted'}),i,i);
  }
  insert.run('friend_requests/in','friend_requests','friend_requests','in','alice',JSON.stringify({fromUid:'alice',toUid:'bob',status:'pending'}),1,1);
  insert.run('friend_requests/out','friend_requests','friend_requests','out','bob',JSON.stringify({fromUid:'bob',toUid:'alice',status:'pending'}),1,1);
  const plans=[];
  const db={prepare(query){const statement=sql.prepare(query);return{bind(...args){return{
    all:async()=>{
      if(query.includes('INDEXED BY idx_cf_request_canonical_'))plans.push(sql.prepare(`EXPLAIN QUERY PLAN ${query}`).all(...args).map(row=>row.detail));
      return{results:statement.all(...args)};
    },
    first:async()=>statement.get(...args)||null,
    run:async()=>statement.run(...args),
  };}};}};
  const app=createWorker(async token=>token),env={DB:db,FIREBASE_PROJECT_ID:'test'};
  for(const [field,value,expected,index] of [
    ['toUid','bob','in','idx_cf_request_canonical_in_status'],
    ['fromUid','bob','out','idx_cf_request_canonical_out_status'],
  ]){
    const request=new Request('https://example.test/v1/firestore/query',{method:'POST',headers:{authorization:'Bearer bob','content-type':'application/json'},
      body:JSON.stringify({parent:'friend_requests',filters:[{field,op:'==',value},{field:'status',op:'==',value:'pending'}]})});
    const response=await app.fetch(request,env);assert.equal(response.status,200);
    const body=await response.json();assert.deepEqual(body.documents.map(document=>document.id),[expected]);
    const plan=plans.at(-1).join('\n');assert.match(plan,new RegExp(index));assert.match(plan,/<expr>=\\?/);
  }
  assert.equal(plans.length,2);
});

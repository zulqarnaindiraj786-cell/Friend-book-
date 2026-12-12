import { canonicalSeed } from './fixtures/canonical.js';
import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { readFileSync } from 'node:fs';
import { createWorker } from '../../worker.js';
import { appDocumentToFirestoreRow } from '../firestore-documents.js';
const migration=n=>readFileSync(new URL(`../migrations/${n}`,import.meta.url),'utf8');

test('numeric and timestamp notification cursors seek without losing privacy, unread state or legacy rows',async()=>{
  const sql=new DatabaseSync(':memory:');
  for(const n of ['0003_additive_interactions.sql','0011_additive_app_documents.sql','0014_additive_firestore_documents.sql','0055_notification_page_indexes.sql'])sql.exec(migration(n));
  const f=sql.prepare('INSERT OR REPLACE INTO friendbook_cf_firestore_documents VALUES (?,?,?,?,?,?,?,?)');
  const l=canonicalSeed(sql);
  for(const uid of ['alice','bob','eve'])f.run(`users/${uid}`,'users','users',uid,uid,JSON.stringify({uid}),1,1);
  for(let i=0;i<160;i++){
    const id=`n${String(i).padStart(3,'0')}`,time=Math.floor((i%80)/4)-15;
    const doc={fromUserId:'alice',toUserId:'bob',isRead:i%3===0,createdAt:i<80?time:{__type:'timestamp',millis:time}};
    if(i%3!==0)f.run(`notifications/${id}`,'notifications','notifications',id,'alice',JSON.stringify(doc),1,1);
    if(i%3!==1)l.run(`notifications/${id}`,'notifications',id,'alice',JSON.stringify({...doc,id}),1);
  }
  // Matching legacy copies must stay hidden if canonical ownership/read state changed.
  for(const [id,canonical] of [['wrong-user',{toUserId:'eve',isRead:false}],['now-read',{toUserId:'bob',isRead:true}]]){
    const old={fromUserId:'alice',toUserId:'bob',isRead:false,createdAt:-5};
    l.run(`notifications/${id}`,'notifications',id,'alice',JSON.stringify(old),1);
    f.run(`notifications/${id}`,'notifications','notifications',id,'alice',JSON.stringify({...old,...canonical}),1,1);
  }
  let fail=false;const plans=[],headPlans=[];
  const db={prepare(q){
    const seek=q.includes('INDEXED BY idx_cf_') && q.includes('quota_notif_rank');
    const head=q.includes('INDEXED BY idx_cf_notif_') && q.includes("parent_path='notifications'") && q.includes('ORDER BY') && !q.includes('quota_notif_rank');
    if(fail && (seek || head))throw Error('storage unavailable');
    const s=sql.prepare(q);return{bind(...a){return{
      all:async()=>{if(seek)plans.push(sql.prepare('EXPLAIN QUERY PLAN '+q).all(...a).map(r=>r.detail));if(head)headPlans.push(sql.prepare('EXPLAIN QUERY PLAN '+q).all(...a).map(r=>r.detail));return{results:s.all(...a)};},
      first:async()=>s.get(...a)||null,
    };}};
  }};
  const app=createWorker(async t=>t),env={DB:db,FIREBASE_PROJECT_ID:'test'};
  const query=async(spec,reference=false,detail=false)=>{
    const filters=[{field:'toUserId',op:'==',value:'bob'},...(spec.unread?[{field:'isRead',op:'==',value:false}]:[]),...(reference?[{field:'fromUserId',op:'==',value:'alice'}]:[])];
    const {unread,...other}=spec;
    const body={parent:'notifications',filters,orderBy:[{field:'createdAt',direction:'DESCENDING'}],...other};
    const res=await app.fetch(new Request('https://local.invalid/v1/firestore/query',{method:'POST',headers:{authorization:'Bearer bob','content-type':'application/json'},body:JSON.stringify(body)}),env);
    assert.equal(res.status,200,await res.clone().text());
    const docs=(await res.json()).documents;
    return detail ? docs.map(({shadowed,...x})=>x) : docs.map(x=>x.id);
  };
  for(const unread of [false,true])for(const cursor of [[99,'z'],[4,'n070'],[0,'n060'],[-15,'n003'],[{__type:'timestamp',millis:99},'z'],[{__type:'timestamp',millis:4},'n159'],[{__type:'timestamp',millis:-15},'n080']])for(const limit of [1,7,20,100]){
    const spec={unread,limit,startAfter:cursor};assert.deepEqual(await query(spec),await query(spec,true),JSON.stringify(spec));
  }
  // Model the proposed matching-id backfill for all unshadowed rows. Cursor
  // pages and unread filtering must return the same IDs and ordering before
  // and after canonical precedence changes. This fixture is not a production
  // cutover authorization and does not cover every historical shape.
  const specs=[];
  for(const unread of [false,true]) for(const startAfter of [undefined,[0,'n060'],[{__type:'timestamp',millis:4},'n159']])
    for(const limit of [1,7,20,100]) specs.push({unread,limit,...(startAfter?{startAfter}:{})});
  const beforePromotion=await Promise.all(specs.map(spec=>query(spec,false,true)));
  const oldRows=sql.prepare(`SELECT l.* FROM friendbook_cf_documents l WHERE l.collection='notifications'
    AND NOT EXISTS (SELECT 1 FROM friendbook_cf_firestore_documents f WHERE f.path=l.path)`).all();
  assert.equal(oldRows.length,0,'historical seeds are canonical before reads');
  const promotedPaths=new Set(oldRows.map(row=>row.path));
  for (const page of beforePromotion) for (const doc of page)
    if (promotedPaths.has(doc.path)) doc.data.id=doc.id; // The documented facade change.
  for(const source of oldRows) {
    const row=appDocumentToFirestoreRow(source), data=JSON.parse(row.document_json);
    data.id=source.doc_id;
    f.run(row.path,row.parent_path,row.collection_id,row.doc_id,row.owner_uid,JSON.stringify(data),row.create_time,row.update_time);
  }
  assert.deepEqual(await Promise.all(specs.map(spec=>query(spec,false,true))),beforePromotion);
  assert.ok(plans.length>0);
  for(const p of plans){const plan=p.join('\n');assert.match(plan,/idx_cf_(?:legacy_)?notif_(?:page|unread)/);assert.match(plan,/<expr>=\?/);assert.match(plan,/<expr><\?/);}
  assert.ok(headPlans.length>0,'initial inbox pages must also use recipient-first indexes');
  for(const p of headPlans){const plan=p.join('\n');assert.match(plan,/idx_cf_notif_(?:page|unread)/);assert.match(plan,/<expr>=\?/);assert.doesNotMatch(plan,/SCAN friendbook_cf_firestore_documents/);}
  // Delta path retains its original ordering and seek; it is not this shortcut.
  const before=plans.length;const delta={limit:20,limitToLast:true,endBefore:[0,'n060']};assert.deepEqual(await query(delta),await query(delta,true));assert.equal(plans.length,before);
  fail=true;
  const request=new Request('https://local.invalid/v1/firestore/query',{method:'POST',headers:{authorization:'Bearer bob','content-type':'application/json'},body:JSON.stringify({parent:'notifications',filters:[{field:'toUserId',op:'==',value:'bob'}],orderBy:[{field:'createdAt',direction:'DESCENDING'}],limit:7,startAfter:[0,'n060']})});
  assert.equal((await app.fetch(request,env)).status,503,'unrelated storage failures must not become empty pages');fail=false;
  // Wrapped historical data takes the existing complete-merge fallback while indexes are available.
  l.run('notifications/wrapped','notifications','wrapped','alice',JSON.stringify({fields:{fromUserId:{stringValue:'alice'},toUserId:{stringValue:'bob'},isRead:{booleanValue:false},createdAt:{integerValue:'-2'}}}),1);
  const wrapped={limit:20,startAfter:[0,'n060']};assert.deepEqual(await query(wrapped),await query(wrapped,true));
  // Without the recipient-first page indexes, fail closed rather than scanning every inbox.
  for(const name of ['idx_cf_notif_page','idx_cf_notif_unread','idx_cf_legacy_notif_page','idx_cf_legacy_notif_unread'])sql.exec(`DROP INDEX ${name}`);
  for(const unread of [false,true])for(const cursor of [[0,'n060'],[{__type:'timestamp',millis:4},'n159']]){
    const spec={unread,limit:20,startAfter:cursor};
    const filters=[{field:'toUserId',op:'==',value:'bob'},...(unread?[{field:'isRead',op:'==',value:false}]:[])];
    const request=new Request('https://local.invalid/v1/firestore/query',{method:'POST',headers:{authorization:'Bearer bob','content-type':'application/json'},body:JSON.stringify({parent:'notifications',filters,orderBy:[{field:'createdAt',direction:'DESCENDING'},...[]],...spec})});
    const response=await app.fetch(request,env);assert.equal(response.status,200);
    assert.ok((await response.json()).documents.every(doc=>doc.data.toUserId==='bob'));
  }
  sql.close();
});

import {createGithubDeviceGrant} from './github-device-grant.mjs';
import {createGithubWriteScope} from './github-write-scope.mjs';
import {createGithubAppWriter} from './github-app-writer.mjs';
import {validSourceBranch} from '../../server/src/ownerTest/repository-catalog.mjs';
export function createDeviceGithubConnections({env,storage,now=Date.now,fetchImpl=fetch}){
 const grants={},allowed=JSON.parse(env.APEX_CF_TEST_GITHUB_WRITE_REPOS??'[]'),profiles=JSON.parse(env.APEX_CF_TEST_GITHUB_CI_PROFILES??'{}'),scope=createGithubWriteScope({approvedRepos:allowed,ciProfiles:profiles});
 for(const kind of ['catalog','writer']){const pre='APEX_CF_TEST_GITHUB_DEVICE_'+kind.toUpperCase()+'_';if(env[pre+'APPROVED']==='true')grants[kind]=createGithubDeviceGrant({kind,clientId:env[pre+'CLIENT_ID'],appId:env[pre+'APP_ID'],installationId:env[pre+'INSTALLATION_ID'],approvedRepos:kind==='writer'?allowed:[],storage,now,fetchImpl});}
 const status=async()=>{const out={};for(const k of ['catalog','writer']){const g=grants[k];if(!g){out[k]={available:false,connected:false};continue;}await g.initialize();out[k]=await g.status();}return out;};
 async function catalogView(){let all,source;try{all=await grants.catalog?.catalog();}catch{}try{source=await grants.writer?.catalog();}catch{}if(!all&&!source)throw Error('github_device_not_connected');
 const byName=new Set(source?.map(r=>r.fullName.toLowerCase())??[]),rows=(all??source).map(r=>({...r,branchAccess:byName.has(r.fullName.toLowerCase()),canWrite:byName.has(r.fullName.toLowerCase())&&scope.eligible(r.fullName)}));return {repositories:rows,catalogComplete:!!all,coverage:all?'all_owner_metadata':'selected_source_only'};}
 const branchCache=new Map(),catalog={catalog:async()=>(await catalogView()).repositories,listBranches:async repo=>{const r=(await catalog.catalog()).find(x=>x.fullName.toLowerCase()===repo.toLowerCase());if(!r?.branchAccess||!grants.writer?.approved(r.fullName))throw Error('github_device_branch_denied');const old=branchCache.get(r.fullName);if(old?.at>now()-120000)return old.rows;const rows=[];for(let p=1;p<=10;p++){const result=await grants.writer.request(r.fullName,'branches?per_page=100&page='+p,'GET');if(!Array.isArray(result)||result.length>100)throw Error('github_device_branch_invalid');rows.push(...result.map(x=>x.name).filter(validSourceBranch));if(result.length<100){const unique=[...new Set(rows)];branchCache.set(r.fullName,{at:now(),rows:unique});return unique;}}throw Error('github_device_branch_limit');}};
 const writer=grants.writer?createGithubAppWriter({catalog,auth:grants.writer,storage,approvedRepos:allowed,ciProfiles:profiles}):null;
 async function action(kind,operation,b){const grant=grants[kind];if(!grant||!['begin','poll','disconnect'].includes(operation))throw Error('github_device_configuration_required');if(operation==='disconnect')branchCache.clear();return grant[operation](b);}
 return {catalog,catalogView,writer,status,action};
}

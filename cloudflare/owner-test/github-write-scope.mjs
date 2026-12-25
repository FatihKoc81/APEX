import {remoteSourceAuditDenied} from './github-source-audits.mjs';
import {validOwnerRepo,validSourceBranch} from '../../server/src/ownerTest/repository-catalog.mjs';
const sha=/^[a-f0-9]{40}$/,candidate=/^apex\/multi-[A-Za-z0-9_-]{1,70}$/;
const denied=/(?:^|\/)(?:\.[^/]+|secrets?|credentials?|sign(?:ing|er)?|keystore|auth(?:entication|orization)?|oauth|keys?|security|policy|guardrails?|budget|approval|release|publish|deploy|firebase|google-services|gradle-wrapper|workflows?|scripts?|config(?:uration)?)(?:[./_-]|$)/i;
const source=/^(?:src\/|app\/src\/|android\/app\/src\/|android-owner\/app\/src\/|game\/|games\/|scenes\/|assets\/|lib\/|test\/|tests\/|res\/)/i;
const extension=/\.(?:tsx?|jsx?|mjs|kt|java|gd|tscn|tres|xml|css|scss|html|json|py|rs|go|swift|dart)$/i;
const sensitiveRepo=/(?:sign(?:ing|er)?|keystore|publisher|export|secret|credential|vault|keyring)/i;
const sensitiveFile=/(?:OwnerTestApi|OwnerMultiApi|OwnerDispatchQueue|OwnerSession|OwnerLogin|OwnerDevice|OwnerTask|OwnerStanding|OwnerProvider|OwnerWorkspace|PlayAccount|AppUpdate|Updater|Billing|Payment|Wallet|OAuth|Auth|Token|Secret|Credential|Budget|Guardrail|Signer|Signing|Policy|Approval|Release|Publish|Deploy|Firebase)/i;
// A separate owner-approved write installation and an independently audited CI
// profile are required. The catalog App never satisfies this capability.
export function createGithubWriteScope({approvedRepos,ciProfiles}={}){
 const approved=new Set((approvedRepos??[]).filter(r=>validOwnerRepo(r)&&!sensitiveRepo.test(r.split('/')[1])).map(r=>r.toLowerCase()));
 function eligible(repo){const profile=ciProfiles?.[repo.toLowerCase()];return !remoteSourceAuditDenied(repo)&&validOwnerRepo(repo)&&approved.has(repo.toLowerCase())&&profile?.verified===true&&profile?.candidateOnly===true&&profile?.noDeploy===true&&sha.test(profile?.workflowSha??'');}
 function path(repo,p){if(!eligible(repo)||typeof p!=='string'||p.length>200||p.includes('\\')||p.startsWith('/')||p.split('/').some(x=>!x||x==='.'||x==='..')||denied.test(p)||sensitiveFile.test(p.split('/').pop())||(!source.test(p)&&!ciProfiles[repo.toLowerCase()]?.allowedPaths?.includes(p))||!extension.test(p))return false;if(repo.toLowerCase()==='fatihkoc81/apex'&&(!Array.isArray(ciProfiles[repo.toLowerCase()]?.allowedPaths)||!ciProfiles[repo.toLowerCase()].allowedPaths.includes(p)||!/^android-owner\/app\/src\/(?:main|test)\/(?:java\/com\/apex\/app\/|res\/)/.test(p)))return false;return true;}
 function verify({repo,sourceBranch,sourceSha,branch,files,userAssigned}){return userAssigned===true&&eligible(repo)&&validSourceBranch(sourceBranch)&&sha.test(sourceSha??'')&&candidate.test(branch??'')&&sourceBranch!==branch&&Array.isArray(files)&&files.length>0&&files.length<=8&&new Set(files).size===files.length&&files.every(p=>path(repo,p));}
 return {eligible,path,verify};
}

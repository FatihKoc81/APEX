// One-time import of two official Google Web OAuth client JSON exports. This
// never creates clients, grants access, calls Google, or bypasses owner consent.
const origin='https://apex-owner-test-isolated.fatihkoc7.workers.dev';
export const googleSetupRedirects=Object.freeze({personal:origin+'/owner-test/personal/oauth/callback',files:origin+'/owner-test/extensions/google/callback'});
const productionId='265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com';
const clientPattern=/^[0-9]{5,24}-[A-Za-z0-9_-]{10,150}\.apps\.googleusercontent\.com$/;
const tokenUri='https://oauth2.googleapis.com/token',authUris=new Set(['https://accounts.google.com/o/oauth2/auth','https://accounts.google.com/o/oauth2/v2/auth']);
const projectPattern=/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/;
const plain=x=>x&&typeof x==='object'&&!Array.isArray(x)&&Object.getPrototypeOf(x)===Object.prototype;
const exact=(x,keys)=>plain(x)&&Object.keys(x).length===keys.length&&keys.every(k=>Object.hasOwn(x,k));
const bad=()=>Object.assign(Error('google_oauth_setup_rejected'),{code:'google_oauth_setup_rejected'});
function parse(raw,kind,denied){if(!exact(raw,['web']))throw bad();const c=raw.web;if(!plain(c)||Object.keys(c).some(x=>!['client_id','client_secret','project_id','auth_uri','token_uri','auth_provider_x509_cert_url','redirect_uris','javascript_origins'].includes(x)))throw bad();
 if(!clientPattern.test(c.client_id??'')||denied.has(c.client_id)||!projectPattern.test(c.project_id??'')||typeof c.client_secret!=='string'||!/^[A-Za-z0-9_-]{16,256}$/.test(c.client_secret)||!authUris.has(c.auth_uri)||c.token_uri!==tokenUri||c.auth_provider_x509_cert_url!==undefined&&c.auth_provider_x509_cert_url!=='https://www.googleapis.com/oauth2/v1/certs'||!Array.isArray(c.redirect_uris)||c.redirect_uris.length!==1||c.redirect_uris[0]!==googleSetupRedirects[kind]||c.javascript_origins!==undefined&&(!Array.isArray(c.javascript_origins)||c.javascript_origins.length))throw bad();
 return {id:c.client_id,secret:c.client_secret,project:c.project_id};
}
export function createGoogleOAuthSelfSetup({storage,env,paired,ownerSub,authClientId,existingOAuth=async()=>false,now=Date.now}){
 const email=env.APEX_CF_TEST_PERSONAL_GOOGLE_OWNER_EMAIL,denied=new Set(String(env.APEX_CF_TEST_DENIED_GOOGLE_CLIENT_IDS??'').split(',').map(x=>x.trim()).filter(Boolean));
 if(authClientId)denied.add(authClientId);
 // Server operator enables this feature once, retaining exact owner pin and
 // production audience denylist. Native apps cannot enable it themselves.
 const enabled=paired===true&&/^paired_[A-Za-z0-9_-]{24,90}$/.test(ownerSub??'')&&env.APEX_CF_TEST_GOOGLE_OAUTH_SELF_SETUP_APPROVED==='true'&&typeof email==='string'&&/^[-A-Za-z0-9._+]+@[-A-Za-z0-9.]+\.[A-Za-z]{2,20}$/.test(email)&&denied.has(productionId)&&!env.APEX_CF_TEST_PERSONAL_OAUTH_CLIENT_ID&&!env.APEX_CF_TEST_PERSONAL_OAUTH_CLIENT_SECRET&&!env.APEX_CF_TEST_FILES_OAUTH_CLIENT_ID&&!env.APEX_CF_TEST_FILES_OAUTH_CLIENT_SECRET;
 const status=async()=>({enabled,configured:enabled&&!!(await storage.read()).googleWorkspaceClientSetup,redirects:googleSetupRedirects,mode:'personal',scope:'read_only',operation:'one_time_import'});
 async function config(){if(!enabled)return null;const v=(await storage.read()).googleWorkspaceClientSetup;if(!v||v.version!==1||v.ownerSub!==ownerSub||v.email!==email||!v.personal||!v.files||denied.has(v.personal.id)||denied.has(v.files.id)||v.personal.id===v.files.id)return null;return v;}
 async function install(input,identity,isAuthorized){if(!enabled||!/^devf_[a-f0-9]{64}$/.test(identity??'')||!exact(input,['personal','files','approved','personalModeConfirmed'])||input.approved!==true||input.personalModeConfirmed!==true||!await isAuthorized()||await existingOAuth())throw bad();const personal=parse(input.personal,'personal',denied),files=parse(input.files,'files',denied);if(personal.project!==files.project||personal.id===files.id||personal.secret===files.secret)throw bad();
 const result=await storage.tx(s=>{if(s.googleWorkspaceClientSetup)throw bad();s.googleWorkspaceClientSetup={version:1,ownerSub,email,personal,files,createdAt:now()};return {configured:true,connected:false,next:'google_consent_required'};});return result;}
 return {status,config,install};
}

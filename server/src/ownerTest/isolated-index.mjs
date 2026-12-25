// Explicit entry point; never import ../index.js, app.js, legacy provider/DB/worker modules.
import {readFileSync} from 'node:fs';
import {GoogleAuth,OAuth2Client} from 'google-auth-library';
import {createOwnerFirestore} from './firestore.mjs';
import {createIsolatedReadCatalog} from './isolated-catalog.mjs';
import {createIsolatedOwnerTestApp,validateIsolatedConfig} from './isolated-app.mjs';
const e=process.env;
if(e.APEX_ISOLATED_TEST_BOOT!=='true')throw Error('isolated_test_boot_disabled');
const cfg=validateIsolatedConfig({project:e.APEX_ISOLATED_TEST_FIRESTORE_PROJECT,database:'(default)',clientId:e.APEX_ISOLATED_TEST_GOOGLE_CLIENT_ID,deniedAudiences:(e.APEX_ISOLATED_TEST_DENIED_GOOGLE_CLIENT_IDS??'').split(',').map(x=>x.trim()).filter(Boolean),ownerEmail:e.APEX_ISOLATED_TEST_VERIFIED_EMAIL,ownerSub:e.APEX_ISOLATED_TEST_VERIFIED_SUB||undefined,enrollHash:e.APEX_ISOLATED_TEST_ENROLL_SHA256||undefined,key:Buffer.from(e.APEX_ISOLATED_TEST_KEY_B64??'','base64')});
if(e.APEX_ISOLATED_TEST_FIRESTORE_CREDENTIALS_FILE!=='/etc/secrets/apex-isolated-test-firestore.json')throw Error('isolated_test_secret_file_required');
const creds=JSON.parse(readFileSync(e.APEX_ISOLATED_TEST_FIRESTORE_CREDENTIALS_FILE,'utf8'));if(creds.project_id!==cfg.project||!creds.client_email?.endsWith('@'+cfg.project+'.iam.gserviceaccount.com')||!creds.private_key?.startsWith('-----BEGIN PRIVATE KEY-----'))throw Error('isolated_test_storage_identity_mismatch');
const google=new OAuth2Client(),firestoreAuth=new GoogleAuth({credentials:{client_email:creds.client_email,private_key:creds.private_key},scopes:['https://www.googleapis.com/auth/datastore']});
const db=createOwnerFirestore({project:cfg.project,database:cfg.database,accessToken:async()=>await firestoreAuth.getAccessToken()??''});
const app=createIsolatedOwnerTestApp({config:cfg,db,verifyGoogle:async(idToken,audience)=>(await google.verifyIdToken({idToken,audience})).getPayload(),repoCatalog:createIsolatedReadCatalog({readToken:e.APEX_ISOLATED_TEST_GITHUB_READ_TOKEN})});
const port=Number(e.PORT??8787);if(!Number.isInteger(port)||port<1||port>65535)throw Error('isolated_test_port_invalid');app.listen(port,()=>console.info('isolated Test read-only catalog listening'));

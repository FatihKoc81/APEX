// Server-only Firebase Auth principal. Never include email/password/API key or ID token in APK or logs.
// Firebase ID tokens are accepted by Firestore REST and evaluated by exact-UID Security Rules.
const PROJECT='apex-owner-test';
const validUid=/^[A-Za-z0-9_-]{12,128}$/;
function claimsOf(token){try{const parts=token.split('.');if(parts.length!==3||parts[1].length>20000)return null;return JSON.parse(Buffer.from(parts[1],'base64url').toString('utf8'));}catch{return null;}}
export function createFirebaseServerAuth({project,apiKey,email,password,uid,fetchImpl=fetch,now=Date.now}){
 if(project!==PROJECT||!/^[A-Za-z0-9_-]{25,100}$/.test(apiKey)||!/^[^@\s]+@[^@\s]+$/.test(email)||typeof password!=='string'||password.length<43||password.length>128||!validUid.test(uid))throw Error('owner_test_firebase_auth_configuration');
 let cached=null,inflight=null;
 async function signIn(){
  const response=await fetchImpl('https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?'+new URLSearchParams({key:apiKey}),{method:'POST',redirect:'error',signal:AbortSignal.timeout(15000),headers:{'Content-Type':'application/json'},body:JSON.stringify({email,password,returnSecureToken:true})});
  if(!response.ok)throw Error('owner_test_firebase_auth_unavailable');
  const j=await response.json(),token=j?.idToken,c=typeof token==='string'?claimsOf(token):null,t=now();
  // HTTPS response is the trusted identity provider; decoded claims are additional configuration checks,
  // not an independently accepted caller assertion. Firestore verifies the actual signature and rules.
  if(j.localId!==uid||!c||c.sub!==uid||c.aud!==project||c.iss!=='https://securetoken.google.com/'+project||c.firebase?.sign_in_provider!=='password'||typeof c.exp!=='number'||c.exp*1000<=t+60000||c.exp*1000>t+3700000||typeof j.expiresIn!=='string'||!/^\d+$/.test(j.expiresIn))throw Error('owner_test_firebase_identity_mismatch');
  const expires=Math.min(c.exp*1000,t+Number(j.expiresIn)*1000)-60000;if(expires<=t)throw Error('owner_test_firebase_token_expired');
  cached={token,expires};return token;
 }
 // No refresh token saved. Reauthenticate once/hour with server-only password and coalesce concurrent requests.
 const accessToken=async()=>{if(cached&&cached.expires>now())return cached.token;if(inflight)return inflight;inflight=signIn().finally(()=>{inflight=null});return inflight;};
 return {accessToken,invalidate:()=>{cached=null}};
}

const LEGACY_AUDIENCE='265748255738-9mj15l6bcdtn1ua4ashbci1e7o1cinrp.apps.googleusercontent.com';
const oauth=/^[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com$/;
export function validateIsolatedConfig(c){
 if(!/^apex-isolated-test-[a-z0-9]{3,10}$/.test(c?.project)||c.project.length>30||c.database!=='(default)'||!oauth.test(c.clientId??'')||c.clientId===LEGACY_AUDIENCE||!Array.isArray(c.deniedAudiences)||!c.deniedAudiences.includes(LEGACY_AUDIENCE)||c.deniedAudiences.includes(c.clientId)||!c.deniedAudiences.every(x=>oauth.test(x))||!/^\S+@\S+\.\S+$/.test(c.ownerEmail??'')||!Buffer.isBuffer(c.key)||c.key.length!==32||!(/^[A-Za-z0-9_-]{6,255}$/.test(c.ownerSub??'')||/^[a-f0-9]{64}$/.test(c.enrollHash??''))||c.ownerSub&&c.enrollHash)throw Error('isolated_test_configuration_invalid');return c;
}

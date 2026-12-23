// Disposable owner-only preview cache. No public URL, no Firestore blob, no persistent disk.
// One MP4 max 28 MiB for 15 minutes; expired previews require explicit new test generation.
export function createOwnerSocialPreviewCache(now=Date.now){let entry=null,deleted=false;const idPattern=/^preview-\d{4}-\d{2}-\d{2}T\d{2}$/;const max=28*1024*1024;
 return {destroy(){deleted=true;entry=null;},async savePreview({id,media}){if(deleted)throw Error('owner_workspace_deleted');const bytes=media?.bytes;if(!idPattern.test(id)||!Buffer.isBuffer(bytes)||bytes.length<16||bytes.length>max||bytes.subarray(4,8).toString()!=='ftyp')throw Error('invalid_social_preview');entry={id,bytes:Buffer.from(bytes),expires:now()+900000};},async getPreview(id){if(deleted||!entry||entry.expires<=now()){entry=null;return null;}return entry.id===id?Buffer.from(entry.bytes):null;}};
}

#!/usr/bin/env python3
"""Owner-launched official Antigravity Remote Agents task bridge. No login or provider API."""
import argparse
import json
import os
import pathlib
import subprocess
import sys
from runner import (Job, Reject, parse_json, text_value, safe_path, MAX_JOB, MAX_FILE,
                    MAX_PAYLOAD, MAX_SOURCE_TOTAL, SECRET_RE, provider_prompt)
ENGINE="antigravity_remote"
OFFICIAL_WEB="https://antigravity.google.com/"
def parse_packet(data):
    raw=parse_json(data,MAX_JOB)
    if not isinstance(raw,dict) or raw.get("engine")!=ENGINE or raw.get("role")!="writer":
        raise Reject("official_remote_proposal_only")
    # Reuse exact approved file/ref constraints, not a Codex execution route.
    j=Job.read({**raw,"engine":"codex_cli"})
    return j
def git(repo,*args,limit=MAX_PAYLOAD):
    proc=subprocess.run(["git","-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","--no-optional-locks","-C",str(repo),*args],
            stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,timeout=15,
            env={k:v for k,v in os.environ.items() if k in ("PATH","HOME","LANG","LC_ALL")})
    if len(proc.stdout)>limit:raise Reject("git_output_limit")
    if proc.returncode:raise Reject("git_read_failed")
    return proc.stdout
def actual_repo(repo,job):
    repo=pathlib.Path(repo).resolve(strict=True)
    if not repo.is_dir():raise Reject("repository_required")
    top=pathlib.Path(git(repo,"rev-parse","--show-toplevel",limit=4096).decode().strip()).resolve()
    if top!=repo:raise Reject("repo_root_required")
    if git(repo,"rev-parse","HEAD",limit=128).decode().strip()!=job.ref["sourceSha"]:
        raise Reject("source_commit_changed")
    branch=git(repo,"branch","--show-current",limit=4096).decode().strip()
    if branch and branch!=job.ref["sourceBranch"]:raise Reject("wrong_source_branch")
    return repo
def check_baseline(repo,job):
    for path,expected in job.files.items():
        # Read only the exact approved source paths, no Git configs/history/credentials.
        object_name=job.ref["sourceSha"]+":"+path
        env={k:v for k,v in os.environ.items() if k in ("PATH","HOME","LANG","LC_ALL")}
        size=subprocess.run(["git","-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","--no-optional-locks","-C",str(repo),"cat-file","-s",object_name],
            stdin=subprocess.DEVNULL,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,timeout=10,env=env)
        if expected is None:
            if size.returncode==0:raise Reject("new_file_already_exists")
            continue
        if size.returncode or not size.stdout.strip().isdigit() or int(size.stdout)>MAX_FILE:raise Reject("source_blob_mismatch")
        if git(repo,"cat-file","blob",object_name,limit=MAX_FILE).decode("utf-8")!=expected:raise Reject("source_blob_mismatch")
def changed_paths(repo):
    pieces=git(repo,"status","--porcelain=v1","-z","--untracked-files=all",limit=50_000).split(b"\0")
    changed=set()
    for item in pieces:
        if not item:continue
        if len(item)<4 or item[2:3]!=b" ":raise Reject("git_status_shape")
        status=item[:2]
        # No staged changes, deletion, rename, conflict, copy, typechange, or executable mode changes.
        if status not in (b" M",b"??"):raise Reject("staged_or_destructive_change")
        name=safe_path(item[3:].decode("utf-8"))
        if name in changed:raise Reject("duplicate_changed_path")
        changed.add(name)
    return changed
def file_text(repo,path):
    file=repo/path
    cur=repo
    for part in pathlib.PurePosixPath(path).parts:
        cur=cur/part
        if cur.is_symlink():raise Reject("symlink_denied")
    st=file.lstat()
    if not file.is_file() or st.st_nlink!=1 or st.st_size>MAX_FILE:raise Reject("invalid_changed_file")
    return text_value(file.read_bytes().decode("utf-8"),MAX_FILE,clean=True)
def prepare(packet,repo):
    job=parse_packet(packet); repo=actual_repo(repo,job);check_baseline(repo,job)
    if changed_paths(repo):raise Reject("workspace_not_clean")
    p=provider_prompt(job)
    return {"engine":ENGINE,"jobId":job.id,"repo":job.repo,"sourceRef":job.ref,
            "status":"owner_remote_session_required","permissionPreset":"Request review",
            "officialWeb":OFFICIAL_WEB,"approvedScope":{"files":list(job.scope),"mode":"proposal_only"},
            "prompt":p+"\nThis is an owner-started official Google Antigravity Remote Agent session. Do not run git add/commit/push, do not make external provider calls, do not publish, sign, deploy, or modify a different file. After editing, run the local bridge collect. APEX independently validates GitHub proposals and runs CI."}
def collect(packet,repo):
    job=parse_packet(packet); repo=actual_repo(repo,job);check_baseline(repo,job)
    paths=changed_paths(repo)
    if not paths.issubset(job.files):raise Reject("change_outside_scope")
    git(repo,"diff","--check","--no-ext-diff","--no-textconv","--",limit=20_000)
    # Git status flags file mode changes as M; reject through diff summary.
    if git(repo,"diff","--summary","--no-ext-diff","--no-textconv","--",limit=20_000).strip():
        raise Reject("mode_or_binary_change")
    result=[]
    for path in job.scope:
        expected=job.files[path]
        if path in paths:
            new=file_text(repo,path)
            if expected!=new:result.append({"path":path,"old":expected,"new":new})
        elif expected is not None and file_text(repo,path)!=expected:
            raise Reject("untracked_scope_mutation")
    if sum(len(p["new"].encode()) for p in result)>MAX_SOURCE_TOTAL:raise Reject("patch_limit")
    obj={"engine":ENGINE,"jobId":job.id,"lease":job.lease,"repo":job.repo,"sourceRef":job.ref,
         "status":"proposal_ready","result":{"patch":result,"summary":f"Antigravity owner remote proposal: {len(result)} files. No provider link or Git commit asserted."}}
    if len(json.dumps(obj,ensure_ascii=False,separators=(",",":")).encode())>MAX_PAYLOAD:raise Reject("result_limit")
    return obj
def save_private(out,payload):
    # Never overwrite an existing owner file. No output inside repo or project tracked files.
    fd=os.open(out,os.O_CREAT|os.O_EXCL|os.O_WRONLY|os.O_NOFOLLOW,0o600)
    with os.fdopen(fd,"w") as f:json.dump(payload,f,ensure_ascii=False,indent=2)
def main():
    ap=argparse.ArgumentParser(description="Prepare/collect a single owner-launched Antigravity Remote Agent proposal; no external calls.")
    ap.add_argument("operation",choices=("prepare","collect"))
    ap.add_argument("--packet",required=True);ap.add_argument("--repo",required=True);ap.add_argument("--output",required=True)
    a=ap.parse_args()
    try:
        repo=pathlib.Path(a.repo).resolve();out=pathlib.Path(a.output).resolve()
        if out==repo or repo in out.parents:raise Reject("output_must_be_outside_repo")
        data=pathlib.Path(a.packet).read_bytes()
        payload=(prepare if a.operation=="prepare" else collect)(data,repo)
        save_private(out,payload)
        print("Owner-only result ready. Git, Play, signing, provider credentials and live Worker unchanged.")
    except (Reject,OSError,subprocess.SubprocessError,UnicodeError):
        print("Proposal not prepared/collected: exact source, approved scope or local validation failed.",file=sys.stderr)
        raise SystemExit(1)
if __name__=="__main__":main()

// Owner complaint 2026-12-12 ("Apex yazılım yapamıyor"): the CEO model answered TASK_STATUS: BLOCKED for an
// ordinary "RESET NIGHT'ı geliştir" order although the executor has GitHub tools for every repository of the owner.
// A BLOCKED verdict now stands only with evidence: a real access/permission error from the tools, or no executor at all.
// Otherwise the turn continues; after MAX_UNPROVEN unproven blocks in a row the block is accepted (no endless paid turns).

export type TurnStatus = "CONTINUE" | "COMPLETE" | "BLOCKED";

export const MAX_UNPROVEN = 3;

const ACCESS_ERROR_RE = /GITHUB_TOKEN|Bad credentials|Resource not accessible|yetkili olmayabilir|HTTP 40[13]\b|\b40[13]\b[^\n]{0,40}(forbidden|unauthori[sz]ed|yetki)|requires authentication|insufficient_quota|kredi(si)? (bitti|yok)|bakiye (yok|yetersiz)|ONAY GEREKLİ/i;

export function hasBlockEvidence(execution: string, executorRan: boolean): boolean {
  if (!executorRan) return true;
  return ACCESS_ERROR_RE.test(execution || "");
}

/** Final status of a turn and the new count of unproven BLOCKED verdicts in a row. */
export function resolveTurnStatus(ceo: TurnStatus, execution: string, executorRan: boolean, unprovenSoFar: number): { status: TurnStatus; unproven: number; overridden: boolean } {
  if (ceo !== "BLOCKED") return { status: ceo, unproven: 0, overridden: false };
  if (hasBlockEvidence(execution, executorRan)) return { status: "BLOCKED", unproven: 0, overridden: false };
  const unproven = unprovenSoFar + 1;
  if (unproven >= MAX_UNPROVEN) return { status: "BLOCKED", unproven, overridden: false };
  return { status: "CONTINUE", unproven, overridden: true };
}

export const BLOCK_OVERRIDE_NOTE = "UYARI (sistem): Önceki tur gerekçesiz BLOCKED dendi. GitHub araçların sahibin TÜM depolarına yazabiliyor (list_files, read_file, edit_file, write_files, open_pull_request); ücretsiz ya da onaylı modellerin (Kimi, Ergo dahil) kullanılması ücretli işlem onayı sayılmaz. Bu tur önce list_files/read_file ile hedef depoyu oku, sonra değişikliği gerçekten yap.";

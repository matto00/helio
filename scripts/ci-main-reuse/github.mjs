// GET-only GitHub REST client: per-request timeout, bounded retries, an overall time budget, and one retry without the
// token on HTTP 403 (the records of a public repository are readable anonymously).
const RETRYABLE = (status) => status === 429 || status >= 500;

export function createClient({
  token,
  repository,
  fetchImpl = fetch,
  sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  now = Date.now,
  timeoutMs = 10000,
  attempts = 3,
  budgetMs = 100000,
}) {
  const deadline = now() + budgetMs;
  let requests = 0;
  let anonymous = 0;

  async function send(path, useToken) {
    let failure;
    for (let attempt = 1; attempt <= attempts; attempt += 1) {
      if (now() > deadline) throw new Error(`time budget used up before GET ${path}`);
      const headers = {
        accept: "application/vnd.github+json",
        "x-github-api-version": "2022-11-28",
        "user-agent": "ci-main-reuse",
      };
      if (useToken) headers.authorization = `Bearer ${token}`;
      try {
        const res = await fetchImpl(`https://api.github.com/repos/${repository}/${path}`, {
          headers,
          signal: AbortSignal.timeout(timeoutMs),
        });
        if (res.ok) return { body: await res.json() };
        if (!RETRYABLE(res.status)) return { status: res.status };
        failure = `HTTP ${res.status}`;
      } catch (e) {
        failure = e.message;
      }
      if (attempt < attempts) await sleep(1000 * attempt);
    }
    throw new Error(`GET ${path} failed: ${failure}`);
  }

  return {
    async get(path) {
      requests += 1;
      if (token) {
        const answer = await send(path, true);
        if (answer.status !== 403) return unwrap(path, answer);
      }
      anonymous += 1;
      return unwrap(path, await send(path, false));
    },
    access() {
      if (requests === 0) return "none";
      return anonymous ? "anonymous" : "token";
    },
  };
}

function unwrap(path, { status, body }) {
  if (status !== undefined) throw new Error(`GET ${path} failed: HTTP ${status}`);
  return body;
}

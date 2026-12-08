import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";

/**
 * E2E용 공고 페이지 서버. 공고는 주소로 등록하고 백엔드가 그 페이지를 읽는다(ADR-017).
 * 테스트마다 다른 공고 본문(공격 문장 등)을 쓰려고 이 테스트 프로세스가 같은 컴퓨터에 작은 HTTP 서버를 띄워 본문을 HTML로 내준다.
 * E2E 백엔드는 내부 주소 읽기를 허용한다(scripts/e2e.sh의 JOB_POSTING_FETCH_ALLOW_PRIVATE_HOSTS).
 * 등록하지 않은 경로는 404라서 "페이지를 읽지 못함"을 재현하는 데도 쓴다.
 */
const pages = new Map<string, string>();
let server: Promise<Server> | null = null;

function escape(text: string) {
  return text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

function start(): Promise<Server> {
  server ??= new Promise((resolve) => {
    const s = createServer((req, res) => {
      const text = pages.get(req.url ?? "");
      if (text === undefined) {
        res.writeHead(404, { "Content-Type": "text/html; charset=utf-8" }).end("<html><body>없는 공고</body></html>");
        return;
      }
      const body = text.split("\n").map((line) => `<p>${escape(line)}</p>`).join("");
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" }).end(`<!doctype html><html><head><title>E2E 공고</title></head><body><main>${body}</main></body></html>`);
    });
    s.unref(); // 테스트가 끝나면 프로세스가 기다리지 않게
    s.listen(0, "127.0.0.1", () => resolve(s));
  });
  return server;
}

async function base() {
  return `http://127.0.0.1:${((await start()).address() as AddressInfo).port}`;
}

/** [text]를 본문으로 내주는 공고 페이지의 주소 */
export async function postingPageUrl(text: string): Promise<string> {
  const path = `/postings/${crypto.randomUUID()}`;
  pages.set(path, text);
  return `${await base()}${path}`;
}

/** 읽을 수 없는(404) 공고 페이지의 주소 */
export async function missingPostingUrl(): Promise<string> {
  return `${await base()}/postings/missing-${crypto.randomUUID()}`;
}

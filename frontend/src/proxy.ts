import { NextResponse, type NextRequest } from "next/server";

/**
 * 로그인과 가입 요청에 접속자 IP를 실어 백엔드로 넘긴다 (REQ-AUTH-06).
 * 백엔드에는 Vercel의 주소만 보이므로 횟수 제한에 쓸 IP를 여기서 알려 준다. 백엔드는 PROXY_SECRET이 맞을 때만 믿는다.
 * x-real-ip는 Vercel이 실제 접속 주소로 덮어쓴다. x-forwarded-for의 앞쪽 값은 보낸 사람이 꾸밀 수 있어 쓰지 않는다.
 */
export function proxy(request: NextRequest) {
  const headers = new Headers(request.headers);
  // 브라우저가 직접 보낸 값은 믿지 않는다
  headers.delete("x-client-ip");
  headers.delete("x-proxy-secret");

  const secret = process.env.PROXY_SECRET;
  if (!secret && process.env.VERCEL_ENV === "production") {
    console.error("PROXY_SECRET이 없어 접속자 IP를 백엔드에 알리지 못합니다. 백엔드와 같은 값을 넣고 다시 배포하세요");
  }
  const ip = headers.get("x-real-ip");
  if (secret && ip) {
    headers.set("x-client-ip", ip);
    headers.set("x-proxy-secret", secret);
  }
  return NextResponse.next({ request: { headers } });
}

export const config = { matcher: ["/api/auth/login", "/api/auth/signup"] };

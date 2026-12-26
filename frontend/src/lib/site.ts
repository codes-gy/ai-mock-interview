/** 운영 주소. Vercel이 빌드 때 넣어 주는 운영 도메인을 쓰고, 로컬에서는 개발 서버 주소를 쓴다 */
export function siteUrl(): string {
  const domain = process.env.VERCEL_PROJECT_PRODUCTION_URL;
  return domain ? `https://${domain}` : "http://localhost:3000";
}

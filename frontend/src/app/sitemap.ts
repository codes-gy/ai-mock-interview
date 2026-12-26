import type { MetadataRoute } from "next";
import { siteUrl } from "@/lib/site";

/** 로그인 없이 볼 수 있는 화면 */
export default function sitemap(): MetadataRoute.Sitemap {
  return ["/", "/signup", "/login"].map((path) => ({ url: `${siteUrl()}${path}` }));
}

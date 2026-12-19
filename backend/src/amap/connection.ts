import { PreconnectPool, preconnectingFetch, tlsConnector } from "../upstream/preconnect.js";

const AMAP_HOST = "restapi.amap.com";

export type AmapConnection = Readonly<{ fetch: typeof fetch; close: () => void }>;

/** AMap closes every connection after one answer, so the next ones are opened ahead of time. */
export function openAmapConnection(): AmapConnection {
  const pool = new PreconnectPool({ connect: tlsConnector(AMAP_HOST) });
  return { fetch: preconnectingFetch(`https://${AMAP_HOST}`, pool), close: () => pool.close() };
}

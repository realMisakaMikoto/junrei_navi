import type { StandInEvent } from "./routing/v3.js";
import type { TravelMode } from "./contract.js";
import type { BaiduMissReason, DistanceBucket } from "./web/baidu-trouble.js";
import type { SourceTrouble } from "./web/source-guard.js";

export type SafeLogEvent = Readonly<{
  level: "info" | "warn" | "error";
  event:
    | "request_complete"
    | "startup"
    | "shutdown"
    | "google_cache_unavailable"
    | StandInEvent
    | `google_web_${SourceTrouble}`
    | "baidu_missed"
    | `baidu_web_${SourceTrouble}`
    | `transit_live_${SourceTrouble}`;
  endpoint?: string;
  statusCode?: number;
  latencyBucket?: LatencyBucket;
  errorCode?: string;
  reason?: BaiduMissReason;
  mode?: TravelMode;
  distanceBucket?: DistanceBucket;
}>;

export interface SafeLogger {
  write(event: SafeLogEvent): void;
}

export type LatencyBucket =
  | "lt_100ms"
  | "100_499ms"
  | "500_1999ms"
  | "2000_4999ms"
  | "5000_9999ms"
  | "gte_10000ms";

export class JsonSafeLogger implements SafeLogger {
  constructor(private readonly sink: (line: string) => void = console.log) {}

  write(event: SafeLogEvent): void {
    this.sink(JSON.stringify(event));
  }
}

export function latencyBucket(milliseconds: number): LatencyBucket {
  if (milliseconds < 100) return "lt_100ms";
  if (milliseconds < 500) return "100_499ms";
  if (milliseconds < 2_000) return "500_1999ms";
  if (milliseconds < 5_000) return "2000_4999ms";
  if (milliseconds < 10_000) return "5000_9999ms";
  return "gte_10000ms";
}

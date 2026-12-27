import { ApiError } from "../errors.js";
import type { RoutesProvider } from "../google/routes.js";
import type { LedgerHealth, QuotaLedger, UpstreamUsageLedger } from "../quota/ledger.js";
import { type AmapRoutesProvider, V2RoutingService } from "../routing/service.js";
import { V3RoutingService } from "../routing/v3.js";
import type { TransitousRoutesProvider } from "../transitous/routes.js";
import { type OwnProvider, DeclaredRegion } from "./declared-region.js";

type OwnProviders = Readonly<{
  google: "enabled" | "disabled";
  amap: "enabled" | "disabled";
  transitous: "enabled" | "disabled";
}>;

export type OwnRoutingDependencies = Readonly<{
  google?: RoutesProvider;
  amap?: AmapRoutesProvider;
  transitous?: TransitousRoutesProvider;
  quota: QuotaLedger & UpstreamUsageLedger;
  clock?: () => number;
}>;

/** The official v3 routing for each request, with whatever providers this server has keys for. */
export class OwnRouting {
  constructor(private readonly dependencies: OwnRoutingDependencies) {}

  get providers(): OwnProviders {
    const { google, amap, transitous, quota } = this.dependencies;
    const health = quota.health();
    const amapHealth = quota.amapHealth();
    return {
      google: state(google !== undefined && health.healthy && health.billingEnabled),
      amap: state(amap !== undefined && amapHealth.healthy && amapHealth.configured && amapHealth.billingEnabled),
      transitous: state(transitous !== undefined),
    };
  }

  /** Refuses right away what there is no key for, before anything is counted. */
  forProvider(provider: OwnProvider, regionDataVersion: string): V3RoutingService {
    if (this.providers[PROVIDER_STATE[provider]] !== "enabled") throw new ApiError("PROVIDER_DISABLED");
    const { google, amap, transitous, quota, clock } = this.dependencies;
    return new V3RoutingService({
      v2: new V2RoutingService({
        regions: new DeclaredRegion(provider, regionDataVersion),
        google: google ?? NO_GOOGLE,
        ...(amap === undefined ? {} : { amap }),
        googleQuota: google === undefined ? NO_GOOGLE : quota,
        upstreamQuota: quota,
      }),
      ...(transitous === undefined ? {} : { transitous }),
      ...(clock === undefined ? {} : { clock }),
    });
  }

  /** Walks come from AMap in mainland China and from Google elsewhere, also in place of a ride. */
  canWalk(provider: OwnProvider): boolean {
    return this.providers[provider === "AMAP" ? "amap" : "google"] === "enabled";
  }
}

const PROVIDER_STATE: Readonly<Record<OwnProvider, keyof OwnProviders>> = {
  GOOGLE: "google",
  AMAP: "amap",
  TRANSITOUS: "transitous",
};

function state(enabled: boolean): "enabled" | "disabled" {
  return enabled ? "enabled" : "disabled";
}

/** Stands where the official server always has Google, and answers for it when there is no key. */
const NO_GOOGLE: RoutesProvider & QuotaLedger = {
  matrix: async () => { throw new ApiError("PROVIDER_DISABLED"); },
  route: async () => { throw new ApiError("PROVIDER_DISABLED"); },
  reserve: () => { throw new ApiError("PROVIDER_DISABLED"); },
  health: (): LedgerHealth => ({ healthy: true, billingEnabled: false }),
  close: () => undefined,
};

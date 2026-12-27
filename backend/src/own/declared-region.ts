import type { JourneyRegion, RegionClassifier } from "../region/classifier.js";
import type { TerritoryRegion, V3Provider } from "../contract.js";

export type OwnProvider = Exclude<V3Provider, "BAIDU">;

const JOURNEYS: Readonly<Record<OwnProvider, JourneyRegion>> = {
  GOOGLE: { provider: "GOOGLE", regions: new Set<TerritoryRegion>(["OTHER"]) },
  AMAP: { provider: "AMAP", regions: new Set<TerritoryRegion>(["MAINLAND_CHINA"]) },
  TRANSITOUS: { provider: "GOOGLE", regions: new Set<TerritoryRegion>(["JAPAN"]) },
};

/**
 * The region the app found for one request. The official server works regions out for itself and
 * pays for the answer; here the asker pays, so the app is taken at its word and the server needs no
 * region data. The version is the app's own and goes back as it came.
 */
export class DeclaredRegion implements RegionClassifier {
  readonly metadata: Readonly<{ version: string }>;
  private readonly journey: JourneyRegion;

  constructor(provider: OwnProvider, regionDataVersion: string) {
    this.metadata = { version: regionDataVersion };
    this.journey = JOURNEYS[provider];
  }

  classify(): TerritoryRegion | undefined {
    return [...this.journey.regions][0];
  }

  classifyJourney(): JourneyRegion {
    return this.journey;
  }
}

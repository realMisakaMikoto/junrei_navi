export type Coordinate = Readonly<{
  latitude: number;
  longitude: number;
}>;

export type TerritoryRegion =
  | "MAINLAND_CHINA"
  | "CHINA_OFFICIAL_MAP_ONLY"
  | "HONG_KONG_SAR"
  | "MACAO_SAR"
  | "CHINA_TAIWAN"
  | "JAPAN"
  | "OTHER";

export type MapProvider = "GOOGLE" | "AMAP";
export type CoordinateSystem = "WGS84" | "GCJ02";

export type RoadMode = "DRIVE" | "BICYCLE" | "WALK";
export type TravelMode = RoadMode | "TRANSIT";
export type RouteObjective = "FASTEST" | "SHORTEST";
export type TransitRoutingPreference = "LESS_WALKING" | "FEWER_TRANSFERS";
export type TransitTravelMode = "BUS" | "SUBWAY" | "TRAIN" | "LIGHT_RAIL" | "RAIL";

export type MatrixRequest = Readonly<{
  mode: RoadMode;
  coordinates: Coordinate[];
  departureTime?: string;
  objective: RouteObjective;
  /**
   * v3 only: the first coordinate is only a start, so nothing is asked about getting back to it.
   * Google then leaves out column 0 and bills n·(n−1) elements; the answer keeps the request's
   * indices. AMap ignores it and answers the full square.
   */
  firstIsOriginOnly?: boolean;
}>;

type TransitTime =
  | Readonly<{ departureTime: string; arrivalTime?: never }>
  | Readonly<{ departureTime?: never; arrivalTime: string }>
  | Readonly<{ departureTime?: never; arrivalTime?: never }>;

export type RouteRequest =
  | Readonly<{
      mode: RoadMode;
      locations: Coordinate[];
    }>
  | (Readonly<{
      mode: "TRANSIT";
      locations: Coordinate[];
      transitRoutingPreference?: TransitRoutingPreference;
      transitTravelModes?: TransitTravelMode[];
    }> & TransitTime);

export type NavigationReservationRequest = Readonly<{
  destinationCount: number;
}>;

export type V2NavigationReservationRequest = Readonly<{
  origin: Coordinate;
  destinations: Coordinate[];
}>;

export type ProviderMetadata = Readonly<{
  provider: MapProvider;
  coordinateSystem: CoordinateSystem;
  regionDataVersion: string;
}>;

export type V2MatrixResponse = NormalizedMatrix & ProviderMetadata;
export type V2RouteResponse = NormalizedRoute & ProviderMetadata;

export type V2NavigationReservation = ProviderMetadata &
  Readonly<{
    reservedDestinations: number;
    executionStrategy: "GOOGLE_NAVIGATION_SDK" | "EXTERNAL_AMAP_MAINLAND";
  }>;

export type V2Policy = Readonly<{
  apiVersion: "2";
  regionDataVersion: string;
  minimumAppVersion: string;
  v1SunsetAt: string;
  providers: Readonly<{
    google: "enabled" | "disabled";
    amap: "enabled" | "disabled";
  }>;
}>;

export type NormalizedMatrixElement = Readonly<{
  originIndex: number;
  destinationIndex: number;
  status: "OK" | "UNREACHABLE";
  distanceMeters?: number;
  durationSeconds?: number;
}>;

export type NormalizedMatrix = Readonly<{
  elements: NormalizedMatrixElement[];
}>;

/** A stop on the way of a ride, between those where the user gets on and off. */
export type TransitStop = Readonly<{
  name: string;
  /** Optional physical halt, normalized to the same WGS-84 reference as the client route. */
  coordinate?: Coordinate;
  arrivalTime?: string;
  departureTime?: string;
  scheduledArrivalTime?: string;
  scheduledDepartureTime?: string;
  platform?: string;
}>;

/** What a railway or bus company says about its line, such as that part of it does not run. */
export type TransitNotice = Readonly<{
  title: string;
  text?: string;
  updatedAt?: string;
  /** A line warning displayed by the provider is not a cancellation of this train. */
  presentation?: "GOOGLE_WARNING" | "GOOGLE_INFO";
  summary?: string;
  /** Only explicit trip impact warrants a banner or speech. False keeps older apps quiet. */
  affectsRide?: boolean;
}>;

export type NormalizedTransitDetails = Readonly<{
  departureStop?: string;
  arrivalStop?: string;
  /** When the ride is expected; by the timetable where nobody follows it on its way. */
  departureTime?: string;
  arrivalTime?: string;
  /**
   * What the timetable says, for a ride that is followed. Without [departureTime] it is a train
   * that only serves as an example: which one the user takes is for them to choose.
   */
  scheduledDepartureTime?: string;
  scheduledArrivalTime?: string;
  realtime?: boolean;
  departurePlatform?: string;
  arrivalPlatform?: string;
  /** What the signs call the entrance to go in by, and the exit to come out of. */
  departureEntrance?: string;
  arrivalExit?: string;
  departureTimeZone?: string;
  arrivalTimeZone?: string;
  lineName?: string;
  lineShortName?: string;
  /** The colours on the signs of the line, as `#rrggbb`. */
  lineColor?: string;
  lineTextColor?: string;
  /** The kind of train, as "快速". */
  service?: string;
  headsign?: string;
  vehicleName?: string;
  vehicleType?: string;
  stopCount?: number;
  stops?: readonly TransitStop[];
  notices?: readonly TransitNotice[];
  /** When the next ones leave that go the same way. */
  laterDepartures?: readonly string[];
  /** When the first and the last one of a day leave the stop to get on at, as "05:12". */
  firstDeparture?: string;
  lastDeparture?: string;
}>;

export type NormalizedRouteStep = Readonly<{
  travelMode: TravelMode;
  distanceMeters: number;
  durationSeconds: number;
  encodedPolyline?: string;
  instruction?: string;
  maneuver?: string;
  transit?: NormalizedTransitDetails;
}>;

export type NormalizedRouteLeg = Readonly<{
  distanceMeters: number;
  durationSeconds: number;
  encodedPolyline?: string;
  steps: NormalizedRouteStep[];
}>;

export type NormalizedRoute = Readonly<{
  distanceMeters: number;
  durationSeconds: number;
  encodedPolyline?: string;
  legs: NormalizedRouteLeg[];
}>;

// v3: one Mapbox base map everywhere, so every shape the client receives is WGS-84.
export type V3Provider = "GOOGLE" | "AMAP" | "TRANSITOUS" | "BAIDU";

export type V3ProviderMetadata = Readonly<{
  provider: V3Provider;
  coordinateSystem: "WGS84";
  regionDataVersion: string;
  attribution?: string;
}>;

export type V3MatrixResponse = NormalizedMatrix & V3ProviderMetadata;
export type V3RouteResponse = NormalizedRoute & V3ProviderMetadata & Readonly<{
  /** Set when a transit request is answered with a walk; `provider` is then the walk's provider. */
  servedMode?: "WALK";
}>;

export type V3Policy = Readonly<{
  apiVersion: "3";
  regionDataVersion: string;
  minimumAppVersion: string;
  providers: Readonly<{
    google: "enabled" | "disabled";
    amap: "enabled" | "disabled";
    transitous: "enabled" | "disabled";
  }>;
}>;

/** One bus ride of a planned route, with no more than it takes to find it. Coordinates are WGS-84. */
export type TransitLiveRequest = Readonly<{
  lineName: string;
  direction?: string;
  departureStop: string;
  arrivalStop: string;
  boarding: Coordinate;
  alighting: Coordinate;
}>;

export type TransitLiveResponse = Readonly<{
  provider: "CHELAILE";
  /** Only where the ride was found and a bus is on its way to it. */
  etaSeconds?: number;
  nextEtaSeconds?: number;
  stopsAway?: number;
  /** When the source was asked, in UTC; only together with `etaSeconds`. */
  observedAt?: string;
}>;

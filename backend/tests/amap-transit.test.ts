import assert from "node:assert/strict";
import test from "node:test";
import { AMAP_LINE_NOTICES_URL, readLineNotices } from "../src/amap/line-notices.js";
import { AMAP_CONVERT_URL, AMAP_REVERSE_GEOCODE_URL, AMAP_TRANSIT_URL, AmapRoutesClient } from "../src/amap/routes.js";
import { normalizeTransitLeg } from "../src/amap/transit.js";
import type { NormalizedRouteStep, RouteRequest } from "../src/contract.js";

const MORNING = { date: "2026-12-28", time: "10:30" };

/** As AMap answers: what it does not know is an empty text, and numbers are texts. */
const METRO = {
  id: "line-1",
  name: "地铁1号线(东站--西站)",
  type: "地铁线路",
  distance: "9000",
  cost: { duration: "1200" },
  polyline: { polyline: "110.01,30.01;110.05,30.05" },
  departure_stop: { name: "钟楼", entrance: { name: "B东北口", location: "110.01,30.01" } },
  arrival_stop: { name: "公园", exit: { name: "C口", location: "110.05,30.05" } },
  via_num: "2",
  via_stops: [{ name: "一站" }, { name: "二站" }],
  bus_time_tips: "",
  bustimetag: "0",
  start_time: "",
  station_start_time: "0512",
  end_time: "",
  station_end_time: "0001",
};

const WALK = {
  distance: "300",
  cost: { duration: "240" },
  steps: [
    { instruction: "向东走", distance: "200", polyline: { polyline: "110,30;110.005,30.005" } },
    { instruction: "右转", distance: "100", polyline: { polyline: "110.005,30.005;110.01,30.01" } },
  ],
};

const TRAIN = {
  id: "train-1",
  time: "5700",
  name: "T7028(上海-南京)",
  trip: "T7028",
  distance: "300041",
  type: "T字头的特快火车",
  departure_stop: { name: "上海", time: "2330", start: "1" },
  arrival_stop: { name: "南京", time: "0105", end: "1" },
  via_stops: [{ name: "苏州", time: "2355", wait: "120" }, { name: "无锡", time: "0012", wait: "120" }],
  spaces: [],
};

test("a metro ride has its stops, gates and hours", () => {
  const [first, second, ride] = stepsOf([{ walking: WALK, bus: { buslines: [METRO] } }]);
  assert.deepEqual([first?.durationSeconds, second?.durationSeconds], [160, 80], "the time of the walk is shared out");
  assert.equal(ride?.durationSeconds, 1200);
  assert.deepEqual(ride?.transit, {
    departureStop: "钟楼",
    arrivalStop: "公园",
    departureEntrance: "B东北口",
    arrivalExit: "C口",
    lineName: "地铁1号线(东站--西站)",
    vehicleType: "SUBWAY",
    stopCount: 3,
    stops: [{ name: "一站" }, { name: "二站" }],
    firstDeparture: "05:12",
    lastDeparture: "00:01",
  });
});

test("physical stops are in WGS-84, and a bad coordinate leaves its stop in sequence", () => {
  const line = { ...METRO, via_stops: [{ name: "一站", location: "121.480000,31.235000" }, { name: "二站", location: "x" }] };
  const stops = stepsOf([{ bus: { buslines: [line] } }])[0]?.transit?.stops;
  const point = stops?.[0]?.coordinate;
  assert.ok(point && point.longitude > 121.474 && point.longitude < 121.477);
  assert.deepEqual(stops?.[1], { name: "二站" });
});

test("odd or missing details cost no route", () => {
  const odd = {
    ...METRO,
    departure_stop: { name: "钟楼", entrance: [] },
    arrival_stop: { name: "公园", exit: { name: "\u0007" } },
    via_num: [],
    via_stops: [{ name: "一站" }, {}],
    station_start_time: "2560",
    station_end_time: [],
    bustimetag: 7,
  };
  assert.deepEqual(stepsOf([{ bus: { buslines: [odd] } }])[0]?.transit, {
    departureStop: "钟楼",
    arrivalStop: "公园",
    lineName: "地铁1号线(东站--西站)",
    vehicleType: "SUBWAY",
  });
});

test("empty lists in optional AMap labels do not cost the ride", () => {
  const line = {
    ...METRO,
    name: [],
    type: [],
    departure_stop: { name: [] },
    arrival_stop: { name: " 公园 " },
  };
  const train = { ...TRAIN, trip: [], arrival_stop: { name: [] } };
  const [metro, railway] = stepsOf([{ bus: { buslines: [line] } }, { railway: train }]);
  assert.equal(metro?.transit?.lineName, undefined);
  assert.equal(metro?.transit?.vehicleType, undefined);
  assert.equal(metro?.transit?.departureStop, undefined);
  assert.equal(metro?.transit?.arrivalStop, "公园");
  assert.equal(metro?.transit?.stopCount, 3);
  assert.equal(railway?.transit?.lineName, undefined);
  assert.equal(railway?.transit?.arrivalStop, undefined);
  assert.equal(railway?.transit?.departureStop, "上海");
  assert.equal(railway?.transit?.vehicleType, "TRAIN");
});

test("AMap says when the last ride may have left", () => {
  const tip = "可能错过末班车，钟楼下1辆（明日）05:12发车";
  const titles = (line: object) => stepsOf([{ bus: { buslines: [{ ...METRO, ...line }] } }])[0]?.transit?.notices;
  assert.deepEqual(titles({ bustimetag: "1", bus_time_tips: tip }), [{ title: tip, affectsRide: true }]);
  assert.deepEqual(titles({ bustimetag: "2" }), [{ title: "不在运营时间内", affectsRide: true }]);
  assert.equal(titles({ bustimetag: "3", bus_time_tips: "钟楼预计05:43到站" }), undefined, "no trouble");
});

test("a train is an example with its own timetable, and nobody knows the hour behind it", () => {
  const late = { ...METRO, bustimetag: "2" };
  const steps = stepsOf([{ bus: { buslines: [late] }, railway: TRAIN }, { bus: { buslines: [late] } }]);
  assert.deepEqual(steps[1]?.transit, {
    departureStop: "上海",
    arrivalStop: "南京",
    lineName: "T7028",
    vehicleType: "TRAIN",
    service: "特快",
    headsign: "南京",
    stopCount: 3,
    stops: [
      { name: "苏州", scheduledArrivalTime: "2026-12-28T23:55:00+08:00" },
      { name: "无锡", scheduledArrivalTime: "2026-12-29T00:12:00+08:00" },
    ],
    scheduledDepartureTime: "2026-12-28T23:30:00+08:00",
    scheduledArrivalTime: "2026-12-29T01:05:00+08:00",
    departureTimeZone: "Asia/Shanghai",
    arrivalTimeZone: "Asia/Shanghai",
  });
  assert.equal(steps[1]?.durationSeconds, 5700);
  assert.equal(steps[0]?.transit?.notices?.length, 1);
  assert.equal(steps[2]?.transit?.notices, undefined);
  const unknown = stepsOf([{ walking: WALK, railway: { ...TRAIN, departure_stop: { name: "上海" }, via_stops: [] } }])[2]?.transit;
  assert.equal(unknown?.scheduledDepartureTime, undefined);
  assert.equal(unknown?.stops, undefined);
});

test("a taxi takes as long as AMap says", () => {
  const taxi = { distance: "5902", price: "", drivetime: "780", polyline: "110.05,30.05;110.06,30.06" };
  const steps = stepsOf([{ bus: { buslines: [METRO] }, taxi }]);
  assert.equal(steps[1]?.travelMode, "DRIVE");
  assert.equal(steps[1]?.durationSeconds, 780);
});

test("what the older interface knows of a line stands with its ride, and whether it matters there", () => {
  const closed = { title: "地铁1号线停运", affectsRide: true };
  const longer = { title: "地铁4号线延时运营", affectsRide: false };
  const notices = readLineNotices({
    route: {
      transits: [
        { emergency: { linetype: "1", eventTagDesc: "停运", ldescription: closed.title, busid: "line-1", busname: "地铁1号线" } },
        { emergency: { linetype: "2", eventTagDesc: "提示", ldescription: longer.title, busid: "line-4", busname: "地铁4号线" } },
        { emergency: { ldescription: "运营信息", busid: "line-2" } },
        { emergency: { linetype: "1", ldescription: [], busid: "line-5" } },
        { emergency: [] },
        "odd",
      ],
    },
  });
  assert.deepEqual([...notices.keys()], ["line-1", "地铁1号线", "line-4", "地铁4号线", "line-2"]);
  assert.equal(notices.get("line-2")?.affectsRide, false);
  const lines = [METRO, { ...METRO, id: "line-3", name: "地铁4号线(南站--北站(东区))" }, { ...METRO, id: "line-9", name: "14路(甲--乙)" }];
  const steps = normalizeTransitLeg(answer([{ bus: { buslines: lines } }]), MORNING, notices).leg.steps;
  assert.deepEqual(steps.map((step) => step.transit?.notices), [[closed], [longer], undefined]);
  assert.equal(readLineNotices({}).size, 0);
});

test("within a city both interfaces are asked, and paid for", async () => {
  const fixture = client({ cities: ["010", "010"] });
  const steps = await fixture.steps();
  assert.deepEqual(steps[0]?.transit?.notices, [{ title: "地铁1号线停运", affectsRide: true }]);
  assert.deepEqual(fixture.asked, [AMAP_TRANSIT_URL, AMAP_LINE_NOTICES_URL]);
  assert.equal(fixture.routeUnits(), 2);
});

test("to another city only one is", async () => {
  const fixture = client({ cities: ["010", "022"] });
  assert.equal(fixture.routeUnits(), 2, "nobody knows the cities yet");
  assert.equal((await fixture.steps())[0]?.transit?.notices, undefined);
  assert.deepEqual(fixture.asked, [AMAP_TRANSIT_URL]);
  assert.equal(fixture.routeUnits(), 1);
});

test("a route does not wait for notices that fail or never come", async () => {
  for (const notices of [async () => new Response(null, { status: 503 }), () => new Promise<Response>(() => {})]) {
    const steps = await client({ cities: ["010", "010"], notices }).steps();
    assert.equal(steps[0]?.transit?.departureStop, "钟楼");
    assert.equal(steps[0]?.transit?.notices, undefined);
  }
});

function stepsOf(segments: object[]): readonly NormalizedRouteStep[] {
  return normalizeTransitLeg(answer(segments), MORNING).leg.steps;
}

function answer(segments: object[]): Record<string, unknown> {
  return { route: { transits: [{ distance: "9300", cost: { duration: "1440" }, segments }] } };
}

function client(options: { cities: readonly string[]; notices?: () => Promise<Response> }) {
  const asked: string[] = [];
  let cities = 0;
  const amap = new AmapRoutesClient({
    apiKey: "0".repeat(32),
    requestStartsPerSecond: 1_000,
    fetch: async (input) => {
      const url = new URL(String(input));
      const endpoint = `${url.origin}${url.pathname}`;
      if (endpoint === AMAP_CONVERT_URL) {
        return amapJson({ locations: (url.searchParams.get("locations") ?? "").replaceAll("|", ";") });
      }
      if (endpoint === AMAP_REVERSE_GEOCODE_URL) {
        const citycode = options.cities[cities++];
        return amapJson({ regeocode: { addressComponent: { citycode, adcode: "110000" } } });
      }
      asked.push(endpoint);
      if (endpoint === AMAP_TRANSIT_URL) return amapJson(answer([{ bus: { buslines: [METRO] } }]));
      if (options.notices !== undefined) return options.notices();
      const emergency = { linetype: "1", ldescription: "地铁1号线停运", busid: "line-1" };
      return amapJson({ route: { transits: [{ emergency }] } });
    },
  });
  const request: RouteRequest = {
    mode: "TRANSIT",
    locations: [{ latitude: 30.1, longitude: 110.1 }, { latitude: 30.2, longitude: 110.2 }],
    departureTime: "2026-12-28T02:30:00Z",
  };
  return {
    asked,
    steps: async () => (await amap.route(request)).legs[0]?.steps ?? [],
    routeUnits: () => amap.usageForRoute({ ...request }).find(({ bucket }) => bucket === "route")?.units,
  };
}

function amapJson(body: Record<string, unknown>): Response {
  return Response.json({ status: "1", infocode: "10000", ...body });
}

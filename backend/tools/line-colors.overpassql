[out:json][timeout:240];
area["ISO3166-1"="CN"][admin_level=2]->.cn;
(
  relation(area.cn)["type"="route"]["route"~"^(subway|light_rail|monorail|tram|train)$"]["colour"];
);
out body bb;

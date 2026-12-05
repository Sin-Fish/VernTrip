-- 「运河文化主题酒店」原先绑定到高德 POI「杭州运河祈利酒店」（B0HBBO6XGX），
-- 该 POI 在携程等预订平台上查无此店，无法给游客提供可预订入口。
-- 改为绑定真实存在的「杭州运河黄龙璀丽酒店」（高德 B0K35U6LBM，丽水路7号），
-- 保留资源名不变，避免影响本地兜底模板和商家侧产品。

INSERT INTO tourism_place (
    city,
    name,
    district,
    address,
    amap_poi_id,
    longitude,
    latitude,
    verification_status,
    source_name
)
VALUES
    ('杭州', '杭州运河黄龙璀丽酒店', '拱墅区', '丽水路7号（香积寺地铁站B口步行410米）', 'B0K35U6LBM', 120.145740, 30.299987, 'VERIFIED', '高德 POI（2026-12-05 核验）')
ON CONFLICT (amap_poi_id) DO UPDATE SET
    name = EXCLUDED.name,
    district = EXCLUDED.district,
    address = EXCLUDED.address,
    longitude = EXCLUDED.longitude,
    latitude = EXCLUDED.latitude,
    verification_status = EXCLUDED.verification_status,
    source_name = EXCLUDED.source_name,
    updated_at = CURRENT_TIMESTAMP;

UPDATE tourism_resource
SET place_id = (SELECT id FROM tourism_place WHERE amap_poi_id = 'B0K35U6LBM'),
    longitude = 120.145740,
    latitude = 30.299987
WHERE name = '运河文化主题酒店';

DELETE FROM tourism_place place
WHERE place.amap_poi_id = 'B0HBBO6XGX'
  AND NOT EXISTS (
      SELECT 1 FROM tourism_resource resource WHERE resource.place_id = place.id
  );

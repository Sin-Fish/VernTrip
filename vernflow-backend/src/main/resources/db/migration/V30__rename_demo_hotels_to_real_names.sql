-- 演示资源改用真实酒店名称展示，避免行程里出现「运河文化主题酒店」这类虚构店名。
-- 地点绑定已在 V23 / V29 完成，这里只改资源名。

UPDATE tourism_resource
SET name = '杭州友好饭店'
WHERE name = '湖滨亲子友好酒店';

UPDATE tourism_resource
SET name = '杭州运河黄龙璀丽酒店'
WHERE name = '运河文化主题酒店';

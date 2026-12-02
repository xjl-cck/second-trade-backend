-- Promote previously seeded children, preserving IDs and product links.
UPDATE category child
JOIN category parent ON parent.id = child.parent_id AND parent.parent_id = 0 AND parent.is_deleted = 0
LEFT JOIN category existing ON existing.parent_id = 0 AND existing.name = child.name AND existing.is_deleted = 0
SET child.parent_id = 0, child.sort = parent.sort * 3 - 2 + child.sort
WHERE parent.name IN ('手机', '服饰', '技能', '母婴', '家具', '文玩', '食品', '图书', '汽车', '五金')
  AND child.name IN ('数码', '电脑', '箱包', '运动', '卡券', '潮玩', '美妆', '个护', '家电', '家装', '珠宝', '礼品', '宠物', '花卉', '游戏', '音像', '电动车', '租房', '设备', '农牧')
  AND child.is_deleted = 0
  AND existing.id IS NULL;

-- Every category remains selectable independently.
UPDATE category
SET sort = CASE name
    WHEN '手机' THEN 1 WHEN '服饰' THEN 4 WHEN '技能' THEN 7
    WHEN '母婴' THEN 10 WHEN '家具' THEN 13 WHEN '文玩' THEN 16
    WHEN '食品' THEN 19 WHEN '图书' THEN 22 WHEN '汽车' THEN 25
    WHEN '五金' THEN 28
END
WHERE parent_id = 0
  AND name IN ('手机', '服饰', '技能', '母婴', '家具', '文玩', '食品', '图书', '汽车', '五金')
  AND is_deleted = 0;

INSERT INTO category (parent_id, name, sort, status, is_deleted)
SELECT 0, seed.name, seed.sort, 1, 0
FROM (
    SELECT '手机' AS name, 1 AS sort
    UNION ALL SELECT '数码', 2
    UNION ALL SELECT '电脑', 3
    UNION ALL SELECT '服饰', 4
    UNION ALL SELECT '箱包', 5
    UNION ALL SELECT '运动', 6
    UNION ALL SELECT '技能', 7
    UNION ALL SELECT '卡券', 8
    UNION ALL SELECT '潮玩', 9
    UNION ALL SELECT '母婴', 10
    UNION ALL SELECT '美妆', 11
    UNION ALL SELECT '个护', 12
    UNION ALL SELECT '家具', 13
    UNION ALL SELECT '家电', 14
    UNION ALL SELECT '家装', 15
    UNION ALL SELECT '文玩', 16
    UNION ALL SELECT '珠宝', 17
    UNION ALL SELECT '礼品', 18
    UNION ALL SELECT '食品', 19
    UNION ALL SELECT '宠物', 20
    UNION ALL SELECT '花卉', 21
    UNION ALL SELECT '图书', 22
    UNION ALL SELECT '游戏', 23
    UNION ALL SELECT '音像', 24
    UNION ALL SELECT '汽车', 25
    UNION ALL SELECT '电动车', 26
    UNION ALL SELECT '租房', 27
    UNION ALL SELECT '五金', 28
    UNION ALL SELECT '设备', 29
    UNION ALL SELECT '农牧', 30
) seed
WHERE NOT EXISTS (
    SELECT 1 FROM category existing
    WHERE existing.parent_id = 0
      AND existing.name = seed.name
      AND existing.is_deleted = 0
);

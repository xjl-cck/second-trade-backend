-- Seed independent marketplace categories. Re-running does not duplicate active categories.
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
    WHERE existing.name = seed.name
      AND existing.is_deleted = 0
);

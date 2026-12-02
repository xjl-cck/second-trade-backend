CREATE TABLE IF NOT EXISTS return_request (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_id BIGINT UNSIGNED NOT NULL COMMENT '订单ID',
    buyer_id BIGINT UNSIGNED NOT NULL COMMENT '买家ID',
    seller_id BIGINT UNSIGNED NOT NULL COMMENT '卖家ID',
    reason VARCHAR(255) NOT NULL COMMENT '退货原因',
    description VARCHAR(1000) DEFAULT NULL COMMENT '退货说明',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '状态 0待审核 1退货中 2已驳回 3退款完成',
    seller_remark VARCHAR(255) DEFAULT NULL COMMENT '卖家处理说明',
    approved_time DATETIME DEFAULT NULL COMMENT '同意时间',
    completed_time DATETIME DEFAULT NULL COMMENT '退款完成时间',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除 0否 1是',
    PRIMARY KEY (id),
    UNIQUE KEY uk_return_request_order (order_id, is_deleted),
    KEY idx_return_request_buyer_id (buyer_id),
    KEY idx_return_request_seller_id (seller_id),
    KEY idx_return_request_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='退货申请表';

CREATE TABLE IF NOT EXISTS outbox_event (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    event_id VARCHAR(64) NOT NULL COMMENT '事件唯一ID，作为消息ID用于追踪和消费幂等',
    event_type VARCHAR(128) NOT NULL COMMENT '事件类型全类名，重投时反序列化使用',
    exchange_name VARCHAR(128) NOT NULL COMMENT '目标交换机',
    routing_key VARCHAR(128) NOT NULL COMMENT '路由键',
    payload MEDIUMTEXT NOT NULL COMMENT '事件内容 JSON',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '状态 0待投递 1投递中 2已投递 3投递失败',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已尝试投递次数',
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间',
    last_error VARCHAR(500) DEFAULT NULL COMMENT '最近一次失败原因',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_outbox_event_id (event_id),
    KEY idx_outbox_status_next (status, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='事务消息出站表';

ALTER TABLE trade_order
    MODIFY COLUMN status TINYINT NOT NULL DEFAULT 0 COMMENT '状态 0待确认 1已成交 2已取消 3已完成 4关单中',
    MODIFY COLUMN address_id BIGINT UNSIGNED DEFAULT NULL COMMENT '下单时选择的收货地址ID',
    MODIFY COLUMN receiver_name VARCHAR(32) DEFAULT NULL COMMENT '收件人快照',
    MODIFY COLUMN receiver_phone VARCHAR(20) DEFAULT NULL COMMENT '联系电话快照',
    MODIFY COLUMN receiver_address VARCHAR(255) DEFAULT NULL COMMENT '收货地址快照';

CREATE TABLE IF NOT EXISTS payment_record (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_id BIGINT UNSIGNED NOT NULL COMMENT '订单ID',
    order_no VARCHAR(64) NOT NULL COMMENT '订单号',
    out_trade_no VARCHAR(64) NOT NULL COMMENT '支付宝商户订单号，回调用它反查订单',
    trade_no VARCHAR(64) DEFAULT NULL COMMENT '支付宝交易号',
    channel VARCHAR(32) NOT NULL DEFAULT 'alipay' COMMENT '支付渠道',
    pay_method VARCHAR(32) NOT NULL DEFAULT 'page' COMMENT '支付方式 page=电脑网站支付',
    amount DECIMAL(10,2) NOT NULL COMMENT '支付金额',
    buyer_id BIGINT UNSIGNED NOT NULL COMMENT '买家ID',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '状态 0待支付 1已支付 2已关闭 3支付异常 4已自动退款',
    paid_time DATETIME DEFAULT NULL COMMENT '支付成功时间',
    notify_time DATETIME DEFAULT NULL COMMENT '最近一次收到通知时间',
    last_error VARCHAR(500) DEFAULT NULL COMMENT '异常原因',
    raw_notify TEXT DEFAULT NULL COMMENT '最近一次通知原文，便于对账和排查',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除 0否 1是',
    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_out_trade_no (out_trade_no),
    KEY idx_payment_order_no (order_no),
    KEY idx_payment_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='支付流水表';

CREATE TABLE IF NOT EXISTS payment_refund (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_id BIGINT UNSIGNED NOT NULL COMMENT '订单ID',
    order_no VARCHAR(64) NOT NULL COMMENT '订单号',
    out_trade_no VARCHAR(64) NOT NULL COMMENT '支付宝商户订单号',
    trade_no VARCHAR(64) DEFAULT NULL COMMENT '支付宝交易号',
    return_request_id BIGINT UNSIGNED NOT NULL COMMENT '退货申请ID',
    out_request_no VARCHAR(64) NOT NULL COMMENT '退款请求号，调用支付宝时用于幂等',
    amount DECIMAL(10,2) NOT NULL COMMENT '应退金额',
    refund_fee DECIMAL(10,2) DEFAULT NULL COMMENT '支付宝返回的实际退款金额',
    fund_change VARCHAR(4) DEFAULT NULL COMMENT '资金是否变动 Y/N',
    status TINYINT NOT NULL DEFAULT 0 COMMENT '状态 0待退款 1退款成功 2退款失败',
    error VARCHAR(500) DEFAULT NULL COMMENT '失败原因',
    refund_time DATETIME DEFAULT NULL COMMENT '退款成功时间',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除 0否 1是',
    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_refund_return_request (return_request_id),
    KEY idx_payment_refund_order_no (order_no),
    KEY idx_payment_refund_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='退款流水表';

UPDATE category child
JOIN category parent ON parent.id = child.parent_id AND parent.parent_id = 0 AND parent.is_deleted = 0
LEFT JOIN category existing ON existing.parent_id = 0 AND existing.name = child.name AND existing.is_deleted = 0
SET child.parent_id = 0, child.sort = parent.sort * 3 - 2 + child.sort
WHERE parent.name IN ('手机', '服饰', '技能', '母婴', '家具', '文玩', '食品', '图书', '汽车', '五金')
  AND child.name IN ('数码', '电脑', '箱包', '运动', '卡券', '潮玩', '美妆', '个护', '家电', '家装', '珠宝', '礼品', '宠物', '花卉', '游戏', '音像', '电动车', '租房', '设备', '农牧')
  AND child.is_deleted = 0
  AND existing.id IS NULL;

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

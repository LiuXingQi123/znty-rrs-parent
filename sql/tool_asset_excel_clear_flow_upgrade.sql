-- ============================================================================
-- 基金和股票独立清空流程增量安装
-- MySQL version: 8.0.33
-- ============================================================================

USE `znty_rrs`;

START TRANSACTION;

-- 只安装缺失的有效定义，保留已有流程及其版本
SET @rrs_fund_clear_needed = NOT EXISTS (
    SELECT 1 FROM `wf_flow_definition` WHERE `flow_key` = 'fund:no-approval' AND `is_deleted` = 0
);
SET @rrs_stock_clear_needed = NOT EXISTS (
    SELECT 1 FROM `wf_flow_definition` WHERE `flow_key` = 'stock:no-approval' AND `is_deleted` = 0
);

INSERT INTO `wf_flow_definition` (
    `name`, `flow_key`, `category`, `description`, `status`, `created_by`,
    `updated_by`, `is_deleted`, `crte_time`, `updt_time`
)
SELECT '基金清空直通流程', 'fund:no-approval', 'fund', '基金独立清空：发起后直接完成', 'active', 1,
       1, 0, NOW(), NOW()
WHERE @rrs_fund_clear_needed = 1
UNION ALL
SELECT '股票清空直通流程', 'stock:no-approval', 'stock', '股票独立清空：发起后直接完成', 'active', 1,
       1, 0, NOW(), NOW()
WHERE @rrs_stock_clear_needed = 1;

-- 保存新流程的画布与已发布版本
INSERT INTO `wf_flow_version` (
    `flow_id`, `flow_key`, `ver_num`, `status`, `publish_note`, `canvas_nodes`,
    `canvas_edges`, `canvas_pan_x`, `canvas_pan_y`, `canvas_zoom`, `published_by`, `published_time`,
    `created_by`, `crte_time`, `updt_time`
)
SELECT definition.id, definition.flow_key, 1, 'active', '初始版本',
       '[{"id":"n101","type":"start","label":"开始","x":360,"y":40,"shape":"circle"},{"id":"n102","type":"approval","label":"发起","x":316,"y":160,"shape":"rect","approvalStrategy":"initiator","approvalPersons":[]},{"id":"n103","type":"end","label":"结束","x":360,"y":320,"shape":"circle"}]',
       '[{"id":"e1","from":"n101","to":"n102","label":"","condRules":[],"condLogic":"AND","routeAction":"auto"},{"id":"e2","from":"n102","to":"n103","label":"清空目标池","condRules":[],"condLogic":"AND","routeAction":"submit"}]',
       0, 0, 1, 1, NOW(), 1, NOW(), NOW()
FROM `wf_flow_definition` definition
WHERE definition.is_deleted = 0
  AND ((definition.flow_key = 'fund:no-approval' AND @rrs_fund_clear_needed = 1)
       OR (definition.flow_key = 'stock:no-approval' AND @rrs_stock_clear_needed = 1));

-- 写入画布中的开始、发起和结束节点
INSERT INTO `wf_flow_node` (
    `version_id`, `flow_id`, `node_id`, `node_type`, `label`, `shape`,
    `pos_x`, `pos_y`, `sort_order`, `crte_time`, `updt_time`
)
SELECT version.id, version.flow_id, seed.node_id, seed.node_type, seed.label, seed.shape,
       seed.pos_x, seed.pos_y, seed.sort_order, NOW(), NOW()
FROM `wf_flow_version` version
INNER JOIN `wf_flow_definition` definition ON definition.id = version.flow_id AND definition.is_deleted = 0
CROSS JOIN (
    SELECT 'n101' AS node_id, 'start' AS node_type, '开始' AS label, 'circle' AS shape, 360 AS pos_x, 40 AS pos_y, 1 AS sort_order
    UNION ALL SELECT 'n102', 'approval', '发起', 'rect', 316, 160, 2
    UNION ALL SELECT 'n103', 'end', '结束', 'circle', 360, 320, 3
) seed
WHERE version.ver_num = 1
  AND ((version.flow_key = 'fund:no-approval' AND @rrs_fund_clear_needed = 1)
       OR (version.flow_key = 'stock:no-approval' AND @rrs_stock_clear_needed = 1));

-- 连接开始到发起，以及发起提交到结束
INSERT INTO `wf_flow_edge` (
    `version_id`, `flow_id`, `edge_id`, `from_node_id`, `to_node_id`, `label`,
    `route_action`, `cond_logic`, `crte_time`, `updt_time`
)
SELECT version.id, version.flow_id, seed.edge_id, origin.id, destination.id, seed.label,
       seed.route_action, 'AND', NOW(), NOW()
FROM `wf_flow_version` version
INNER JOIN `wf_flow_definition` definition ON definition.id = version.flow_id AND definition.is_deleted = 0
CROSS JOIN (
    SELECT 'e1' AS edge_id, 'n101' AS origin_id, 'n102' AS destination_id, '' AS label, 'auto' AS route_action
    UNION ALL SELECT 'e2', 'n102', 'n103', '清空目标池', 'submit'
) seed
INNER JOIN `wf_flow_node` origin ON origin.version_id = version.id AND origin.node_id = seed.origin_id
INNER JOIN `wf_flow_node` destination ON destination.version_id = version.id AND destination.node_id = seed.destination_id
WHERE version.ver_num = 1
  AND ((version.flow_key = 'fund:no-approval' AND @rrs_fund_clear_needed = 1)
       OR (version.flow_key = 'stock:no-approval' AND @rrs_stock_clear_needed = 1));

-- 发起节点由系统记录为当前操作人提交，不创建人工审批待办
INSERT INTO `wf_node_approval_config` (
    `node_id`, `approval_strategy`, `approval_remark`, `crte_time`, `updt_time`
)
SELECT node.id, 'initiator', '当前操作人发起清空，系统自动完成该节点', NOW(), NOW()
FROM `wf_flow_node` node
INNER JOIN `wf_flow_version` version ON version.id = node.version_id
INNER JOIN `wf_flow_definition` definition ON definition.id = version.flow_id AND definition.is_deleted = 0
WHERE version.ver_num = 1 AND node.node_id = 'n102'
  AND ((version.flow_key = 'fund:no-approval' AND @rrs_fund_clear_needed = 1)
       OR (version.flow_key = 'stock:no-approval' AND @rrs_stock_clear_needed = 1));

COMMIT;

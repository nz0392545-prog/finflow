-- Install once after eladmin.sql. Existing menu numbers are allocated by MySQL.
-- Only super_admin receives these menus automatically.
START TRANSACTION;
INSERT INTO sys_menu(pid,sub_count,type,title,menu_sort,icon,path,i_frame,cache,hidden,create_time)
VALUES(NULL,1,0,'财务管理',2,'money','finflow',0,0,0,NOW());
SET @ff_root = LAST_INSERT_ID();
INSERT INTO sys_menu(pid,sub_count,type,title,name,component,menu_sort,icon,path,i_frame,cache,hidden,permission,create_time)
VALUES(@ff_root,4,1,'费用与预算','FinFlow','finflow/index',1,'money','expenses',0,0,0,'finflow:view',NOW());
SET @ff_page = LAST_INSERT_ID();
INSERT INTO sys_menu(pid,type,title,menu_sort,i_frame,permission,create_time) VALUES
(@ff_page,2,'发起费用报销',1,0,'finflow:submit',NOW()),
(@ff_page,2,'部门经理初审',2,0,'finflow:manage',NOW()),
(@ff_page,2,'财务复核入账',3,0,'finflow:audit',NOW()),
(@ff_page,2,'调整部门预算',4,0,'finflow:budget',NOW());
INSERT INTO sys_roles_menus(menu_id,role_id)
SELECT m.menu_id,r.role_id FROM sys_menu m CROSS JOIN sys_role r
WHERE (m.menu_id IN (@ff_root,@ff_page) OR m.pid=@ff_page) AND r.code='super_admin';
COMMIT;

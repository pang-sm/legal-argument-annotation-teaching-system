package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.ApiException;
import com.nju.lawarg.common.port.TaskAccess;
import com.nju.lawarg.common.port.TaskAccessPort;
import com.nju.lawarg.identity.domain.RoleCode;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.UUID;

/**
 * 授权判定的唯一入口：账号有效 → 角色 → 业务归属 → 对象版本。
 * 角色只决定“能进入哪类入口”，业务归属必须另行成立。
 */
@Service
public class AuthorizationPolicy {

    private final TaskAccessPort taskAccess;

    public AuthorizationPolicy(TaskAccessPort taskAccess) {
        this.taskAccess = taskAccess;
    }

    public CurrentUser requireAuthenticated() {
        return CurrentUserHolder.require();
    }

    public CurrentUser requireRole(RoleCode... roles) {
        CurrentUser user = requireAuthenticated();
        boolean ok = Arrays.stream(roles).anyMatch(user::has);
        if (!ok) {
            throw ApiException.forbidden("当前账号不具备该操作所需角色");
        }
        return user;
    }

    public CurrentUser requireAdmin() {
        return requireRole(RoleCode.ADMIN);
    }

    /** 当前角色与活动归属相交后的投影，供列表过滤与界面能力使用。 */
    public TaskAccess currentTaskAccess(UUID taskId) {
        return currentAccess(taskId, requireAuthenticated());
    }

    /** 读取任务元数据：创建者、管理者或活动成员。 */
    public TaskAccess requireTaskRead(UUID taskId) {
        CurrentUser user = requireAuthenticated();
        TaskAccess access = currentAccess(taskId, user);
        if (!access.exists()) {
            throw ApiException.notFound("任务不存在或不可访问");
        }
        if (!access.canReadTask()) {
            throw ApiException.forbidden("未被分配到该任务");
        }
        return access;
    }

    /** 指定裁定者：可读取他人真实提交并作出裁定。 */
    public TaskAccess requireTaskAdjudicator(UUID taskId) {
        CurrentUser user = requireRole(RoleCode.ADJUDICATOR);
        TaskAccess access = currentAccess(taskId, user);
        if (!access.exists()) {
            throw ApiException.notFound("任务不存在或不可访问");
        }
        if (!access.canAdjudicate()) {
            throw ApiException.forbidden("只有本任务指定裁定者可以执行该操作");
        }
        return access;
    }

    /** 本任务有效标注员：可读写本人切割、草稿与提交。 */
    public TaskAccess requireTaskAnnotator(UUID taskId) {
        CurrentUser user = requireRole(RoleCode.ANNOTATOR);
        TaskAccess access = currentAccess(taskId, user);
        if (!access.exists()) {
            throw ApiException.notFound("任务不存在或不可访问");
        }
        if (!access.canWriteOwnAnnotation()) {
            throw ApiException.forbidden("当前账号不是本任务的有效标注员");
        }
        return access;
    }

    /** 任务创建者或经授权管理者。 */
    public TaskAccess requireTaskManager(UUID taskId) {
        CurrentUser user = requireRole(RoleCode.CREATOR);
        TaskAccess access = currentAccess(taskId, user);
        if (!access.exists()) {
            throw ApiException.notFound("任务不存在或不可访问");
        }
        if (!access.creator() && !access.manager()) {
            throw ApiException.forbidden("只有任务创建者或被授权管理者可以执行该操作");
        }
        return access;
    }

    private TaskAccess currentAccess(UUID taskId, CurrentUser user) {
        TaskAccess access = taskAccess.taskAccess(taskId, user.userId());
        boolean manager = access.manager() && user.has(RoleCode.CREATOR);
        boolean creator = access.creator() && user.has(RoleCode.CREATOR);
        boolean annotator = access.annotator() && user.has(RoleCode.ANNOTATOR);
        boolean adjudicator = access.adjudicator() && user.has(RoleCode.ADJUDICATOR);
        return new TaskAccess(taskId, access.exists(), creator, manager, annotator, adjudicator,
                manager || annotator || adjudicator);
    }
}

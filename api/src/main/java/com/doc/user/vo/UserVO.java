package com.doc.user.vo;

import com.doc.user.entity.User;
import lombok.Data;
import org.springframework.beans.BeanUtils;

import java.time.LocalDateTime;

// 用户响应 VO
@Data
public class UserVO {
    // 用户 ID
    private Long id;

    // 用户名
    private String username;

    // 角色
    private String role;

    // 状态
    private Integer status;

    // 创建时间
    private LocalDateTime createTime;

    public static UserVO from(User user) {
        UserVO vo = new UserVO();
        BeanUtils.copyProperties(user, vo);
        return vo;
    }
}

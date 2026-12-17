package com.doc.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.doc.user.entity.User;
import org.apache.ibatis.annotations.Select;

// 用户 Mapper
public interface UserMapper extends BaseMapper<User> {
    /**
     * 根据用户名查询用户
     * @param username 用户名
     * @return 用户信息
     */
    @Select("SELECT * FROM user WHERE username = #{username}")
    User selectByUsername(String username);
}

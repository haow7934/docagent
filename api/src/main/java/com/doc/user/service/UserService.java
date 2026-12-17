package com.doc.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.doc.user.dto.LoginDTO;
import com.doc.user.dto.RegisterDTO;
import com.doc.user.entity.User;
import com.doc.user.vo.LoginVO;
import com.doc.user.vo.UserVO;

/**
 *用户服务
 */
public interface UserService extends IService<User> {
    /**
     * 用户登录
     * @param loginDTO 登录信息
     * @return 登录结果
     */
    LoginVO login(LoginDTO loginDTO);

    /**
     * 用户注册
     * @param registerDTO 注册信息
     * @return 用户信息
     */
    UserVO register(RegisterDTO registerDTO);

    /**
     * 根据用户名查询用户
     * @param username 用户名
     * @return 用户信息
     */
    User getUserByUsername(String username);

    /**
     * 刷新令牌
     * @param refreshToken 刷新令牌
     * @return 新的访问令牌
     */
    String refreshToken(String refreshToken);
}

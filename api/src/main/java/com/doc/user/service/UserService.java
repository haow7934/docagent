package com.doc.user.service;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.exception.BusinessException;
import com.doc.common.exception.TokenException;
import com.doc.common.security.JwtConstants;
import com.doc.common.security.JwtUtils;
import com.doc.document.dto.DocumentCreateDTO;
import com.doc.document.service.DocumentService;
import com.doc.user.dto.LoginDTO;
import com.doc.user.dto.RegisterDTO;
import com.doc.user.entity.User;
import com.doc.user.mapper.UserMapper;
import com.doc.user.vo.LoginVO;
import com.doc.user.vo.UserVO;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

// 用户注册、登录、查询与令牌刷新。
@Slf4j
@Service
public class UserService extends ServiceImpl<UserMapper, User> {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private DocumentService documentService;

    @Value("classpath:onboarding/manual.md")
    private Resource manual;

    /**
     * 用户登录
     * @param loginDTO 登录信息
     * @return 登录结果
     */
    public LoginVO login(LoginDTO loginDTO) {
        // 查询用户
        User user = userMapper.selectByUsername(loginDTO.getUsername());
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }

        // 校验状态
        if (user.getStatus() == 0) {
            throw new BusinessException(ErrorCodeEnum.PERMISSION_ERROR);
        }

        // 校验密码
        if (!passwordEncoder.matches(loginDTO.getPassword(), user.getPassword())) {
            throw new BusinessException(ErrorCodeEnum.PASSWORD_ERROR);
        }

        // 生成令牌
        String accessToken = JwtUtils.generateToken(user.getId(), user.getUsername(), user.getRole());
        String refreshToken = JwtUtils.generateRefreshToken(user.getId());

        // 构建响应
        LoginVO loginVO = new LoginVO();
        loginVO.setAccessToken(accessToken);
        loginVO.setRefreshToken(refreshToken);

        loginVO.setUser(UserVO.from(user));

        return loginVO;
    }

    /**
     * 用户注册
     * @param registerDTO 注册信息
     * @return 用户信息
     */
    public UserVO register(RegisterDTO registerDTO) {
        // 校验用户是否已存在
        if (userMapper.selectByUsername(registerDTO.getUsername()) != null) {
            throw new BusinessException(ErrorCodeEnum.USER_EXISTED);
        }

        // 创建用户
        User user = new User();
        user.setUsername(registerDTO.getUsername());
        user.setPassword(passwordEncoder.encode(registerDTO.getPassword()));
        user.setRole("USER"); // 默认角色
        user.setStatus(1); // 默认启用
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());

        // 保存用户，直接调用 Mybatis-Plus 的 save 方法
        save(user);

        // 新用户默认有一篇使用手册。协同服务连不上时建不出来，账号照样注册成功
        try {
            DocumentCreateDTO dto = new DocumentCreateDTO();
            dto.setTitle("DocAgent 使用手册");
            dto.setContent(manual.getContentAsString(StandardCharsets.UTF_8));
            documentService.create(dto, user.getId());
        } catch (IOException | RuntimeException e) {
            log.warn("使用手册创建失败: userId={}", user.getId(), e);
        }

        // 构建响应
        return UserVO.from(user);
    }

    /**
     * 根据用户名查询用户
     * @param username 用户名
     * @return 用户信息
     */
    public User getUserByUsername(String username) {
        return userMapper.selectByUsername(username);
    }

    /**
     * 刷新令牌
     * @param refreshToken 刷新令牌
     * @return 新的访问令牌
     */
    public String refreshToken(String refreshToken) {
        Long userId;
        try {
            // 只认刷新令牌：访问令牌不能拿来续期
            userId = JwtUtils.parseRefreshToken(refreshToken)
                    .get(JwtConstants.TOKEN_CLAIM_USER_ID, Long.class);
        } catch (TokenException e) {
            throw new BusinessException(ErrorCodeEnum.TOKEN_ERROR);
        }
        User user = getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }
        return JwtUtils.generateToken(user.getId(), user.getUsername(), user.getRole());
    }
}

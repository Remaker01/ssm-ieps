package com.ieps.controller;

import com.ieps.common.Const;
import com.ieps.common.ServerResponse;
import com.ieps.pojo.RolePerm;
import com.ieps.pojo.User;
import com.ieps.pojo.UserInfo;
import com.ieps.service.RolePermService;
import com.ieps.service.LoginRateLimiter;
import com.ieps.service.UserService;
import com.ieps.util.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

import javax.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Created by ljw
 */
@Controller
public class LoginController {
    
    @Autowired
    private UserService userService;
    
    @Autowired
    private RolePermService rolePermService;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private LoginRateLimiter loginRateLimiter;
    
    /**
     * 根路径默认进入公开首页
     * @return
     */
    @RequestMapping(value = {"/", "/home", "/goHome.do"}, method = RequestMethod.GET)
    public String root() {
        return "home";
    }

    /**
     * 通过userNum和userPwd登录系统
     * @param userNum
     * @param userPwd
     * @return JWT token
     */
    @RequestMapping(value = {"/login", "/login.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<?> login(String userNum, String userPwd, HttpServletRequest request) {

        // 滑动窗口限流：按 IP + 账号维度，防止暴力破解
        String clientIp = getClientIp(request);
        if (!loginRateLimiter.isAllowed(clientIp, userNum)) {
            return ServerResponse.createByErrorMessage("尝试过于频繁，请稍后再试！");
        }

        ServerResponse<User> response = userService.login(userNum, userPwd);
        
        if (response.isSuccess()) {
            // 登录成功，清除该维度的失败记录
            loginRateLimiter.clear(clientIp, userNum);
            User loginUser = response.getData();
            String accessToken = jwtUtil.generateAccessToken(loginUser);
            String[] refreshResult = jwtUtil.generateRefreshToken(loginUser);
            String refreshToken = refreshResult[0];
            String jti = refreshResult[1];

            // 将 Refresh Token 存入 Redis（7 天）
            userService.storeRefreshToken(userNum, jti, 7 * 24 * 3600);
            
            Map<String, String> tokens = new HashMap<>();
            tokens.put("accessToken", accessToken);
            tokens.put("refreshToken", refreshToken);
            return ServerResponse.createBySuccess("登录成功，请尽情享用！", tokens);
        }
        
        return response;
    }

    /**
     * 获取客户端真实 IP（兼容 Nginx 反代场景）
     */
    private String getClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
    
    /**
     * 根据roleId获取菜单
     * @param userNum
     * @param roleId
     * @param request
     * @return
     */
    @RequestMapping(value = {"/getMenu", "/getMenu.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<?> getMenu(String userNum, Integer roleId, HttpServletRequest request) {
        User user = (User) request.getAttribute(Const.REQUEST_CURRENT_USER);
        Integer effectiveRoleId = roleId;
        if (user != null && user.getRoleId() != null) {
            effectiveRoleId = user.getRoleId();
        }
        if (effectiveRoleId == null) {
            return ServerResponse.createByErrorMessage("无法识别当前用户角色，请重新登录后再试！");
        }
    
        // if (user != null && !user.getUserNum().equals(userNum)) {
        //     return ServerResponse.createByErrorMessage("安全检查不通过，用户已过时或不存在！");
        // }
        
        ServerResponse<List<RolePerm>> perm = rolePermService.getMenu(effectiveRoleId);
        
        if (perm.getStatus() != 0) {
            return ServerResponse.createByErrorMessage(perm.getMsg());
        }
        
        return ServerResponse.createBySuccess(perm.getMsg(), perm.getData().get(0).getPermList());
    }
    
    /**
     * 注册用户信息
     * @param user
     * @param userInfo
     * @param roleId
     * @return
     */
    @RequestMapping(value = {"/register", "/register.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<String> register(User user, UserInfo userInfo, int roleId) {
        return userService.register(user, userInfo, roleId);
    }
    
    /**
     * 根据userNum检查用户原始密码是否正确
     * @param userNum
     * @param userPwd
     * @param request
     * @return
     */
    @RequestMapping(value = {"/checkUserPwdWithUserNum", "/checkUserPwdWithUserNum.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<String> checkUserPwdWithUserNum(String userNum, String userPwd, HttpServletRequest request) {
        User activeUser = (User) request.getAttribute(Const.REQUEST_CURRENT_USER);
        if (activeUser == null) {
            return ServerResponse.createByErrorMessage("登录状态已失效，请重新登录后再试！");
        }

        return userService.checkUserPwdWithUserNum(activeUser.getUserNum(), userPwd);
    }
    
    /**
     * 退出系统
     * GET 请求兼容旧逻辑（直接跳转登录页）
     * POST 请求携带 refreshToken 进行服务端失效
     */
    @RequestMapping(value = {"/logout", "/logout.do"}, method = RequestMethod.GET)
    public String logout() {
        return "redirect:/login";
    }
    
    @RequestMapping(value = {"/logout", "/logout.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<String> logoutWithRevoke(String refreshToken) {
        if (refreshToken != null && jwtUtil.validateRefreshToken(refreshToken)) {
            String jti = jwtUtil.getJtiFromRefreshToken(refreshToken);
            if (jti != null) {
                userService.revokeRefreshToken(jti);
            }
        }
        return ServerResponse.createBySuccessMessage("退出成功");
    }

    /**
     * 进入系统首页
     * @return
     */
    @RequestMapping(value = {"/index", "/goIndex.do"}, method = RequestMethod.GET)
    public String goIndex() {
        return "common/index";
    }
    
    /**
     * 登录页面
     * @return
     */
    @RequestMapping(value = {"/login", "/goLogin.do"}, method = RequestMethod.GET)
    public String goLogin() {
        return "common/login";
    }
    
    /**
     * 注册页面
     * @return
     */
    @RequestMapping(value = {"/register", "/goRegister.do"}, method = RequestMethod.GET)
    public String goRegister() {
        return "common/register";
    }
    
    /**
     * 忘记密码页面
     * @return
     */
    /**
     * 换取新的 Access Token
     * 前端在收到 401 时，携带 Refresh Token 调用此接口
     */
    @RequestMapping(value = {"/refresh", "/refresh.do"}, method = RequestMethod.POST)
    @ResponseBody
    public ServerResponse<?> refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.trim().isEmpty()) {
            return ServerResponse.createByErrorMessage("Refresh Token 不能为空");
        }

        // 1. 校验 Refresh Token 签名和类型
        if (!jwtUtil.validateRefreshToken(refreshToken)) {
            return ServerResponse.createByErrorMessage("Refresh Token 无效或已过期，请重新登录");
        }

        // 2. 从 Redis 校验
        String jti = jwtUtil.getJtiFromRefreshToken(refreshToken);
        if (jti == null) {
            return ServerResponse.createByErrorMessage("Refresh Token 格式异常，请重新登录");
        }

        String userNum = userService.validateRefreshTokenInRedis(jti);
        if (userNum == null) {
            return ServerResponse.createByErrorMessage("Refresh Token 已被吊销，请重新登录");
        }

        // 3. 获取最新用户信息并签发新的 Access Token
        User freshUser = userService.getUserByUserNum(userNum);
        if (freshUser == null) {
            return ServerResponse.createByErrorMessage("用户不存在，请重新登录");
        }
        if (freshUser.getUserStatus() == 0) {
            userService.revokeRefreshToken(jti);
            return ServerResponse.createByErrorMessage("账号已被锁定，请联系管理员");
        }

        String newAccessToken = jwtUtil.generateAccessToken(freshUser);

        Map<String, String> result = new HashMap<>();
        result.put("accessToken", newAccessToken);
        return ServerResponse.createBySuccess(result);
    }

    @RequestMapping(value = {"/forget-password", "/goForgetPwd.do"}, method = RequestMethod.GET)
    public String goForgotPwd() {
        return "common/forgetPwd";
    }
    //            首页
    // 重要通知详情
    @RequestMapping(value = {"/informs/detail", "/goShowInformDetail.do", "/goShowInfoemDetail.do"}, method = RequestMethod.GET)
    public String goShowInformDetail() {
        return "show/showInformDetail";
    }
    
    // 重要通知详情
    @RequestMapping(value = {"/informs", "/goShowInformMore.do"}, method = RequestMethod.GET)
    public String goShowInformMore() {
        return "show/showInformMore";
    }

    @RequestMapping(value = {"/items", "/goShowItemMore.do"}, method = RequestMethod.GET)
    public String goShowItemMore() {
        return "show/showItemMore";
    }
    
    @RequestMapping(value = {"/items/detail", "/goShowItemDetail.do"}, method = RequestMethod.GET)
    public String goShowItemDetail() {
        return "show/showItemDetail";
    }
    
    @RequestMapping(value = {"/downloads", "/goShowDownLoadMore.do"}, method = RequestMethod.GET)
    public String goShowDownLoadMore() {
        return "show/showDownLoadMore";
    }
}

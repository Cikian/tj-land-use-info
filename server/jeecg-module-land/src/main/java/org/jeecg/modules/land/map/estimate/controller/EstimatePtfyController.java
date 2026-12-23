package org.jeecg.modules.land.map.estimate.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.aspect.annotation.AutoLog;
import org.jeecg.modules.land.map.estimate.entity.EstimatePtfy;
import org.jeecg.modules.land.map.estimate.mapper.EstimatePtfyMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;


/**
 * @Description: 配套分析 · 配套估算 · 各行政区划配套费系数
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-23
 * @Version V1.0
 *
 * <p>大屏「配套分析管理 → 配套估算」面板用。两个接口：
 * <pre>
 *   列表 → GET  /land/estimate/ptfy/list
 *   保存 → POST /land/estimate/ptfy/save     body：{ xzqh, ptfy }（按行政区划新增或更新）
 * </pre>
 *
 * <p><b>★ 权限只加在写接口上</b>：{@code list} 不加（查询类接口不加权限是本工程的一致口径，
 * 见 {@code WarningLevelController} 类注释）；{@code save} 挂 {@code @RequiresRoles("admin")}
 * —— 系数是全系统共用的计算口径，只允许管理员改。这里按角色而不按按钮权限码控制，
 * 是因为新按钮权限码需要另外在菜单里登记并授权，管理员角色则天然具备。
 *
 * <p><b>★ 校验失败一律 {@code Result.error(中文msg)}，绝不抛 500</b>：
 * 大屏面板只认 {@code success === false} 并原样弹 {@code message}。
 */
@Slf4j
@Api(tags = "配套分析-配套费系数")
@RestController
@RequestMapping("/land/estimate/ptfy")
public class EstimatePtfyController {

    @Autowired
    private EstimatePtfyMapper estimatePtfyMapper;

    @AutoLog(value = "配套费系数-列表")
    @ApiOperation(value = "各行政区划配套费系数", notes = "xzqh 为行政区名称，「默认」行为兜底值")
    @GetMapping(value = "/list")
    public Result<List<EstimatePtfy>> list() {
        try {
            return Result.OK(estimatePtfyMapper.selectList(null));
        } catch (Exception e) {
            log.error("查询配套费系数失败", e);
            return Result.error("查询配套费系数失败：" + e.getMessage());
        }
    }

    @AutoLog(value = "配套费系数-保存")
    @ApiOperation(value = "按行政区划保存配套费系数", notes = "xzqh 已存在则更新，不存在则新增")
    @RequiresRoles("admin")
    @PostMapping(value = "/save")
    public Result<EstimatePtfy> save(@RequestBody EstimatePtfy body) {
        String xzqh = body == null ? null : trimToNull(body.getXzqh());
        BigDecimal ptfy = body == null ? null : body.getPtfy();
        if (xzqh == null) {
            return Result.error("行政区划不能为空");
        }
        if (ptfy == null || ptfy.signum() < 0) {
            return Result.error("配套费系数不能为空，且不能为负数");
        }
        try {
            EstimatePtfy row = new EstimatePtfy()
                    .setId(IdWorker.getIdStr())
                    .setXzqh(xzqh)
                    .setPtfy(ptfy);
            estimatePtfyMapper.upsert(row);
            // 重新读一次：已存在的行政区返回的是库里的原 id，而不是本次生成的新 id
            return Result.OK(estimatePtfyMapper.selectOne(
                    new LambdaQueryWrapper<EstimatePtfy>().eq(EstimatePtfy::getXzqh, xzqh)));
        } catch (Exception e) {
            log.error("保存配套费系数失败", e);
            return Result.error("保存配套费系数失败：" + e.getMessage());
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

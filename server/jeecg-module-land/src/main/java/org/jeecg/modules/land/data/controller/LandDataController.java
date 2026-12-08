package org.jeecg.modules.land.data.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.apache.shiro.authz.annotation.RequiresRoles;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.aspect.annotation.AutoLog;
import org.jeecg.common.system.query.QueryGenerator;
import org.jeecg.modules.land.data.entity.Facility;
import org.jeecg.modules.land.data.entity.Land;
import org.jeecg.modules.land.data.service.IFacilityService;
import org.jeecg.modules.land.data.service.ILandService;
import org.jeecg.modules.land.data.vo.FacilityOptionVO;
import org.jeecg.modules.land.data.vo.LandOptionVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;

import java.util.List;
import java.util.Map;

/**
 * @Description: 数据管理 · 宗地 / 配套项目 基础查询接口
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-09-18
 * @Version: V1.0
 *
 * <p>统一前缀 {@code /land/data}。这一层不是「数据管理模块」的完整实现
 * （录入/导入/移除见方案 2.3.1（三），另行开发），
 * 只提供**档案管理与收发文管理共同依赖的两个联动下拉**：
 *
 * <pre>
 *   第一步：选出让宗地   →  GET /land/data/land/options
 *   第二步：选配套项目   →  GET /land/data/facility/options?crzdbh=xxx
 * </pre>
 *
 * <p><b>权限</b>：这一层是档案、收发文与道路验收移交台账录入时共用的<b>只读基础数据</b>
 * （宗地下拉、配套项目下拉、行政区划下拉），被四个业务页面复用，
 * 因此用 {@code Logical.OR} 放行「任意一个业务页面的读取权限」，
 * 避免为此单独造一个「公共查询」权限码而增加授权负担。
 *
 * <p>涉及的权限码（均为 {@code menu_type=2} 的按钮权限）：
 * <pre>
 *   land:archive:list / add / edit
 *   land:docReceive:list / add / edit
 *   land:docSend:list / add / edit
 *   land:ledger:list / add / edit / archive
 * </pre>
 */
@Slf4j
@Api(tags = "数据管理-宗地与配套项目")
@RestController
@RequestMapping("/land/data")
public class LandDataController {

    /**
     * 说明：这些下拉被三处复用——档案新增/编辑、收文登记/编辑、发文登记/编辑；
     * 只授其中一处权限的角色也必须能拉到下拉数据，否则页面会「能打开但选不了项目」。
     *
     * <p>注意：{@code @RequiresPermissions} 的 value 必须是编译期常量表达式，
     * Java 不允许引用「数组类型的 static final 字段」，因此下面每个接口都写了完整的字符串数组，
     * 没有抽成公共常量。
     */

    @Autowired
    private ILandService landService;

    @Autowired
    private IFacilityService facilityService;

    /**
     * 宗地下拉（联动第一步）。
     *
     * @param keyword 出让宗地编号 / 地块名称 模糊
     * @param xzqh    行政区划精确过滤
     * @param limit   返回条数上限（默认 50，最大 200）
     */
    @AutoLog(value = "数据管理-宗地下拉")
    @ApiOperation(value = "宗地下拉", notes = "按出让宗地编号/地块名称模糊搜索，返回时附带该宗地下的配套项目数量")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/land/options")
    public Result<List<LandOptionVO>> landOptions(@RequestParam(name = "keyword", required = false) String keyword,
                                                  @RequestParam(name = "xzqh", required = false) String xzqh,
                                                  @RequestParam(name = "limit", required = false) Integer limit) {
        return Result.OK(landService.queryOptions(keyword, xzqh, limit));
    }

    /** 宗地详情（选中后自动带出地块名称、行政区划等） */
    @AutoLog(value = "数据管理-宗地详情")
    @ApiOperation(value = "宗地详情")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/land/queryById")
    public Result<Land> landById(@RequestParam(name = "id", required = false) String id,
                                 @RequestParam(name = "crzdbh", required = false) String crzdbh) {
        Land land = id != null ? landService.queryById(id) : landService.queryByCrzdbh(crzdbh);
        if (land == null) {
            return Result.error("未找到对应的出让宗地");
        }
        return Result.OK(land);
    }

    /** 行政区划下拉（从已有宗地数据聚合） */
    @AutoLog(value = "数据管理-行政区划下拉")
    @ApiOperation(value = "行政区划下拉")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/land/xzqhOptions")
    public Result<List<Map<String, Object>>> xzqhOptions() {
        return Result.OK(landService.queryXzqhOptions());
    }

    /**
     * 配套项目下拉（联动第二步，必须带 crzdbh）。
     *
     * @param crzdbh  出让宗地编号（必传）
     * @param keyword 配套项目名称模糊
     * @param limit   返回条数上限
     */
    @AutoLog(value = "数据管理-配套项目下拉")
    @ApiOperation(value = "配套项目下拉", notes = "必须先选宗地；只返回该宗地下的配套项目")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/facility/options")
    public Result<List<FacilityOptionVO>> facilityOptions(@RequestParam(name = "crzdbh", required = false) String crzdbh,
                                                          @RequestParam(name = "keyword", required = false) String keyword,
                                                          @RequestParam(name = "limit", required = false) Integer limit) {
        return Result.OK(facilityService.queryOptions(crzdbh, keyword, limit));
    }

    /**
     * 跨宗地的配套项目搜索（档案查询页的项目名称条件用；也是录入弹窗「道路类候选」的来源）。
     *
     * <p>P1-10 新增两个可选参数，都不传时行为与改动前完全一致：
     * <ul>
     *   <li>{@code category}：配套类别模糊过滤（传「道路」= ptsslb LIKE '%道路%'）；</li>
     *   <li>{@code roadFirst}：true 时把名称/类别里带「道路」的排到最前。</li>
     * </ul>
     * 响应结构不变（仍是 {@code List<FacilityOptionVO>}）。
     */
    @AutoLog(value = "数据管理-配套项目全局搜索")
    @ApiOperation(value = "配套项目全局搜索",
            notes = "不限宗地，供查询条件使用；可选 category（配套类别模糊）/ roadFirst（道路类优先）")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/facility/search")
    public Result<List<FacilityOptionVO>> facilitySearch(@RequestParam(name = "keyword", required = false) String keyword,
                                                         @RequestParam(name = "limit", required = false) Integer limit,
                                                         @RequestParam(name = "category", required = false) String category,
                                                         @RequestParam(name = "roadFirst", required = false) Boolean roadFirst) {
        return Result.OK(facilityService.searchOptions(keyword, limit, category, roadFirst));
    }

    /** 配套项目详情 */
    @AutoLog(value = "数据管理-配套项目详情")
    @ApiOperation(value = "配套项目详情")
    @RequiresPermissions(value = {
            "land:archive:list", "land:archive:add", "land:archive:edit",
            "land:docReceive:list", "land:docReceive:add", "land:docReceive:edit",
            "land:docSend:list", "land:docSend:add", "land:docSend:edit",
            "land:ledger:list", "land:ledger:add", "land:ledger:edit", "land:ledger:archive",
            "land:handover:list", "land:handover:add", "land:handover:edit", "land:handover:archive",
            "land:completion:list", "land:completion:add", "land:completion:edit"}, logical = Logical.OR)
    @GetMapping(value = "/facility/queryById")
    public Result<Facility> facilityById(@RequestParam(name = "id", required = true) String id) {
        Facility facility = facilityService.queryById(id);
        if (facility == null) {
            return Result.error("未找到对应的配套项目");
        }
        return Result.OK(facility);
    }

    /**
     * 说明：首页看板的两个统计端点（原 {@code /dashboard} 与
     * {@code /facility/dashboard}）已迁到统计域，见
     * {@code org.jeecg.modules.land.stat.home.controller.HomeStatController}：
     * <pre>
     *   GET /land/stat/home/landOverview
     *   GET /land/stat/home/pendingFacility
     * </pre>
     * data 域不再保留第二份看板实现，避免两处口径各自演化。
     *
     * <p>同理，原来的 {@code /facility/warning/detail}（首页预警行「查看」）也已迁走，
     * 换成 {@code GET /land/stat/home/warningDetail}：旧实现按 {@code l.xzqh} 过滤，
     * 而区级预警的分组列是 {@code xzqh2} —— 区级点「查看」永远查不到数据；
     * 迁到 stat/home 后与预警行共用同一个 {@code warningRates} 片段与同一套分组列。
     */

    @AutoLog(value = "经营性用地-分页列表")
    @ApiOperation(value = "经营性用地-分页列表")
    // @RequiresPermissions("land:data:land:list")
    @GetMapping(value = "/land/list")
    public Result<IPage<Land>> landList(Land land,
                                        @RequestParam(name = "pageNo", defaultValue = "1") Integer pageNo,
                                        @RequestParam(name = "pageSize", defaultValue = "10") Integer pageSize,
                                        HttpServletRequest request) {
        QueryWrapper<Land> wrapper = QueryGenerator.initQueryWrapper(land, request.getParameterMap());
        wrapper.orderByDesc("create_time");
        return Result.OK(landService.page(new Page<>(pageNo, pageSize), wrapper));
    }

    @AutoLog(value = "经营性用地-添加")
    @ApiOperation(value = "经营性用地-添加", notes = "出让宗地编号必填且不可重复")
    // @RequiresPermissions("land:data:land:add")
    @PostMapping(value = "/land/add")
    public Result<?> addLand(@RequestBody Land land) {
        landService.createLand(land);
        return Result.OK("创建成功！");
    }

    @AutoLog(value = "经营性用地-编辑")
    @ApiOperation(value = "经营性用地-编辑")
    // @RequiresPermissions("land:data:land:edit")
    @RequestMapping(value = "/land/edit", method = {RequestMethod.PUT, RequestMethod.POST})
    public Result<?> editLand(@RequestBody Land land) {
        landService.updateLand(land);
        return Result.OK("更新成功");
    }

    @AutoLog(value = "经营性用地-删除")
    @ApiOperation(value = "经营性用地-删除", notes = "逻辑删除")
    // @RequiresPermissions("land:data:land:delete")
    @DeleteMapping(value = "/land/delete")
    public Result<?> deleteLand(@RequestParam(name = "id") String id) {
        if (landService.queryById(id) == null) {
            return Result.error("删除失败不存在");
        }
        landService.removeLand(id);
        return Result.OK("删除成功");
    }

    @AutoLog(value = "配套项目-分页列表")
    @ApiOperation(value = "配套项目-分页列表")
    // @RequiresPermissions("land:data:facility:list")
    @GetMapping(value = "/facility/list")
    public Result<IPage<Facility>> facilityList(Facility facility,
                                                @RequestParam(name = "pageNo", defaultValue = "1") Integer pageNo,
                                                @RequestParam(name = "pageSize", defaultValue = "10") Integer pageSize,
                                                HttpServletRequest request) {
        QueryWrapper<Facility> wrapper = QueryGenerator.initQueryWrapper(facility, request.getParameterMap());
        wrapper.eq("delFlag", "0");
        wrapper.orderByDesc("createTime");
        return Result.OK(facilityService.page(new Page<>(pageNo, pageSize), wrapper));
    }

    @AutoLog(value = "配套项目-添加")
    @ApiOperation(value = "配套项目-添加", notes = "必须挂到已有宗地，配套项目名称不可重复")
    // @RequiresPermissions("land:data:facility:add")
    @PostMapping(value = "/facility/add")
    public Result<?> addFacility(@RequestBody Facility facility) {
        facilityService.createFacility(facility);
        return Result.OK("创建成功！");
    }

    @AutoLog(value = "配套项目-编辑")
    @ApiOperation(value = "配套项目-编辑")
    // @RequiresPermissions("land:data:facility:edit")
    @RequestMapping(value = "/facility/edit", method = {RequestMethod.PUT, RequestMethod.POST})
    public Result<?> editFacility(@RequestBody Facility facility) {
        facilityService.updateFacility(facility);
        return Result.OK("更新成功");
    }

    @AutoLog(value = "配套项目-删除")
    @ApiOperation(value = "配套项目-删除", notes = "逻辑删除，delFlag 置为 1")
    // @RequiresPermissions("land:data:facility:delete")
    @DeleteMapping(value = "/facility/delete")
    public Result<?> deleteFacility(@RequestParam(name = "id") String id) {
        Facility facility = facilityService.queryById(id);
        if (facility == null) {
            return Result.error("删除失败不存在");
        }
        facility.setDelFlag("1");
        facilityService.updateById(facility);
        return Result.OK("删除成功");
    }
}

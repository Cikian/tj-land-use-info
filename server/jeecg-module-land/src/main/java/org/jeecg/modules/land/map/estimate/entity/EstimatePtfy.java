package org.jeecg.modules.land.map.estimate.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * @Description: 配套估算 · 各行政区划配套费系数
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-23
 * @Version V1.0
 *
 * <p>表 {@code land_estimate_ptfy}，建表与种子脚本
 * {@code jeecg-module-land/src/main/resources/sql/map/01_land_estimate_ptfy.sql}。
 * 数据来源：旧库 {@code nutzwk_ywk.default_supporting_fee}（11 行逐字平移）。
 *
 * <p><b>为什么要有这张表</b>：配套估算（旧版 ptgsAnalysis 的道路配套费算法）按
 * 行政区划取一个系数（ptfy），预估配套费 = Σ(道路长度 × 等级单价) × 系数 × 1.1
 * ~ Σ(长度 × 55) × 系数 × 1.3（万元）。系数随政策调整，做成数据表由大屏面板
 * 维护，改口径不用发版。
 *
 * <p><b>★ 取值规则沿用旧接口 getPtfy</b>：{@code xzqh} 为行政区界图层里的行政区名称；
 * 该区 {@code ptfy} 为 0 或没有记录时，用 {@code xzqh =「默认」} 的那一行
 * （解析在前端 ptfyFor 里做，本表只负责存取）。
 */
@Data
@Accessors(chain = true)
@TableName("land_estimate_ptfy")
public class EstimatePtfy implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    /** 行政区划（行政区界图层 XZQH 的值；「默认」为兜底行） */
    private String xzqh;

    /** 配套费系数 */
    private BigDecimal ptfy;

    private String createBy;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    private String updateBy;

    @JsonFormat(timezone = "GMT+8", pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;

    @TableLogic
    private Integer delFlag;
}

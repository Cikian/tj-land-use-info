package org.jeecg.modules.land.map.estimate.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.jeecg.modules.land.map.estimate.entity.EstimatePtfy;

/**
 * @Description: 配套估算 · 各行政区划配套费系数 Mapper
 * @Author: 星际空间（天津）科技发展有限公司
 * @Date: 2026-12-23
 * @Version V1.0
 *
 * <p>用注解 SQL 而不是 XML：只有一句按行政区划保存的语句，没有动态条件
 * （与 {@code ProcessWarningLevelMapper} 同一取舍）。
 */
@Mapper
public interface EstimatePtfyMapper extends BaseMapper<EstimatePtfy> {

    /**
     * 按行政区划保存：该区已有记录就更新系数，没有就新增。
     *
     * <p>{@code xzqh} 上有唯一键，所以用 ON DUPLICATE KEY 而不是「先查再插」：
     * 大屏上两个人同时保存同一个区时，先查再插会撞唯一键报 500。
     * 之前被逻辑删除过的行也会在这里恢复（{@code del_flag} 归 0）。
     */
    @Insert("INSERT INTO land_estimate_ptfy (id, xzqh, ptfy, create_time) "
            + "VALUES (#{id}, #{xzqh}, #{ptfy}, NOW()) "
            + "ON DUPLICATE KEY UPDATE ptfy = #{ptfy}, update_time = NOW(), del_flag = 0")
    int upsert(EstimatePtfy row);
}

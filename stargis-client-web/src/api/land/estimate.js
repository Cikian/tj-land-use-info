import { javaGetAction, javaPostAction } from '@/api/manageJava'

/**
 * 配套估算 · 各行政区划配套费系数
 * ===============================================================
 * 后端：org.jeecg.modules.land.map.estimate.controller.EstimatePtfyController
 *       统一前缀 `/land/estimate/ptfy`，表 land_estimate_ptfy
 *       （数据来源：旧库 default_supporting_fee，见 sql/map/01_land_estimate_ptfy.sql）。
 *
 * 【为什么走 manageJava】接口由 jeecg（Spring Boot，VUE_BUSINESS_JAVA_URL）提供，
 * `@/api/manage` 走的是中台，打到 4548 会 404（AGENTS.md §3.6 第 2 条）。
 *
 * 【取值规则】前端拿到的是全部行，某区的系数为 0 或没有该区的记录时，
 * 用 xzqh =「默认」的那一行（与旧接口 getPtfy 一致，见 estimate.js 的 ptfyFor）。
 */
export const estimatePtfyUrl = {
  list: '/land/estimate/ptfy/list',
  save: '/land/estimate/ptfy/save'
}

/** 全部行政区划的系数 */
export const loadEstimatePtfyList = () => javaGetAction(estimatePtfyUrl.list)

/** 按行政区划保存系数（已有则更新，没有则新增）；params：{ xzqh, ptfy } */
export const saveEstimatePtfyValue = params => javaPostAction(estimatePtfyUrl.save, params)

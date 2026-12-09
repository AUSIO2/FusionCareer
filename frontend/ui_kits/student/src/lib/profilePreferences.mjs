// Presentation choices; persisted values continue to follow the formal Profile contract.
export const ANY_PREFERENCE = '都可以'
export const JOB_INTENTION_OPTIONS = ['学术教职', '党政机关', '新闻媒体', '企业公司', '其他'].map(label => ({ label }))
export const CATEGORY_OPTIONS = [
  { label: '新闻媒体', value: 'MEDIA' }, { label: '企业公司', value: 'ENTERPRISE' },
  { label: '党政机关', value: 'GOVERNMENT' }, { label: '学术教职', value: 'ACADEMIC' },
  { label: '其他', value: 'OTHER' },
]
export const REGION_CITY_MAP = {
  上海: ['上海'],
  江苏: ['南京', '苏州', '无锡', '南通', '常州', '扬州', '徐州', '盐城', '泰州', '镇江', '宿迁', '淮安', '连云港'],
  浙江: ['杭州', '宁波', '温州', '绍兴', '嘉兴', '金华', '台州', '舟山', '湖州', '衢州', '丽水'],
  安徽: ['合肥', '芜湖', '蚌埠', '淮南', '马鞍山', '铜陵', '安庆', '黄山', '阜阳', '宿州'],
  福建: ['福州', '厦门', '泉州', '漳州', '莆田', '三明', '南平', '龙岩', '宁德'],
  山东: ['济南', '青岛', '烟台', '潍坊', '济宁', '临沂', '淄博', '菏泽', '威海', '东营', '滨州'],
  北京: ['北京'],
  天津: ['天津'],
  河北: ['石家庄', '唐山', '保定', '邯郸', '沧州', '廊坊', '张家口', '承德', '秦皇岛'],
  山西: ['太原', '大同', '运城', '临汾', '长治', '晋城'],
  内蒙古: ['呼和浩特', '包头', '鄂尔多斯', '赤峰'],
  广东: ['广州', '深圳', '东莞', '佛山', '珠海', '惠州', '中山', '汕头', '江门', '湛江', '茂名'],
  广西: ['南宁', '桂林', '柳州', '梧州', '北海'],
  海南: ['海口', '三亚', '儋州'],
  湖北: ['武汉', '宜昌', '襄阳', '黄石', '荆州', '十堰'],
  湖南: ['长沙', '株洲', '湘潭', '衡阳', '常德', '郴州', '岳阳'],
  河南: ['郑州', '洛阳', '开封', '南阳', '许昌', '新乡', '焦作', '安阳'],
  江西: ['南昌', '赣州', '九江', '上饶', '吉安', '宜春'],
  四川: ['成都', '绵阳', '德阳', '南充', '宜宾', '达州', '乐山', '泸州'],
  重庆: ['重庆'],
  云南: ['昆明', '大理', '丽江', '曲靖', '玉溪', '西双版纳'],
  贵州: ['贵阳', '遵义', '六盘水', '安顺'],
  西藏: ['拉萨', '日喀则', '昌都'],
  陕西: ['西安', '咸阳', '宝鸡', '渭南', '汉中', '延安'],
  甘肃: ['兰州', '天水', '白银', '酒泉', '张掖'],
  新疆: ['乌鲁木齐', '喀什', '伊宁', '库尔勒'],
  青海: ['西宁', '海东'],
  宁夏: ['银川', '石嘴山', '吴忠'],
  辽宁: ['沈阳', '大连', '鞍山', '抚顺', '锦州', '盘锦'],
  吉林: ['长春', '吉林市', '四平', '延吉'],
  黑龙江: ['哈尔滨', '齐齐哈尔', '牡丹江', '大庆', '佳木斯'],
  香港: ['香港'],
  澳门: ['澳门'],
  台湾: ['台北', '新北', '桃园', '台中', '台南', '高雄'],
}


export const CITY_INTENTION_OPTIONS = Object.entries(REGION_CITY_MAP).map(([province, cities]) =>
  cities.length === 1 && cities[0] === province ? {label: province, value: province} :
  {label: province, selectable: false, children: cities.map(city => ({label: city, value: city}))})
export const preferencePathValue = path => path.filter(Boolean).join('-')
export function normalizePreferenceList(values) {
  const result = [...new Set((Array.isArray(values) ? values : []).map(String).map(v => v.trim()).filter(Boolean))]
  return result.includes(ANY_PREFERENCE) ? [ANY_PREFERENCE] : result
}
export function parsePreferenceList(value) {
  if (Array.isArray(value)) return normalizePreferenceList(value)
  if (value == null || value === '') return []
  const text = String(value).trim()
  if (text.startsWith('[')) { try { const parsed = JSON.parse(text); if (Array.isArray(parsed)) return normalizePreferenceList(parsed) } catch {} }
  return normalizePreferenceList(text.split(/[,，、;；\n]+/))
}
export function buildSpacePatch(current, previous, expectedVersion, fields) {
  const set = {}, clear = []
  for (const field of fields) {
    let next = current[field], before = previous[field]
    if (field === 'intentionCity') { next = parsePreferenceList(next); before = parsePreferenceList(before) }
    if (JSON.stringify(next) === JSON.stringify(before)) continue
    if (next == null || next === '') clear.push(field)
    else set[field] = next
  }
  if (typeof set.intentionOrder === 'string' && set.intentionOrder.length > 64) throw new Error('就业意向最多 64 个字符，请精简选择')
  return {expectedVersion, set, clear}
}

const REGION_CSV = `# FusionCareer administrative region registry
# Code system: six-digit county-and-above administrative division codes (GB/T 2260 semantics).
# Snapshot: 2023-06-30; mainland rows derived from the National Bureau of Statistics 2023 publication.
# Municipality city identities use the agreed prefecture grouping codes: 110100/120100/310100/500100.
# Columns: level,code,province_code,canonical_name,extra_aliases(pipe-separated)
level,code,province_code,canonical_name,aliases
P,110000,110000,北京市,
P,120000,120000,天津市,
P,130000,130000,河北省,
P,140000,140000,山西省,
P,150000,150000,内蒙古自治区,内蒙古
P,210000,210000,辽宁省,
P,220000,220000,吉林省,
P,230000,230000,黑龙江省,
P,310000,310000,上海市,
P,320000,320000,江苏省,
P,330000,330000,浙江省,
P,340000,340000,安徽省,
P,350000,350000,福建省,
P,360000,360000,江西省,
P,370000,370000,山东省,
P,410000,410000,河南省,
P,420000,420000,湖北省,
P,430000,430000,湖南省,
P,440000,440000,广东省,
P,450000,450000,广西壮族自治区,广西
P,460000,460000,海南省,
P,500000,500000,重庆市,
P,510000,510000,四川省,
P,520000,520000,贵州省,
P,530000,530000,云南省,
P,540000,540000,西藏自治区,西藏
P,610000,610000,陕西省,
P,620000,620000,甘肃省,
P,630000,630000,青海省,
P,640000,640000,宁夏回族自治区,宁夏
P,650000,650000,新疆维吾尔自治区,新疆
P,710000,710000,台湾省,台湾
P,810000,810000,香港特别行政区,香港
P,820000,820000,澳门特别行政区,澳门
C,110100,110000,北京市,北京
C,120100,120000,天津市,天津
C,130100,130000,石家庄市,
C,130200,130000,唐山市,
C,130300,130000,秦皇岛市,
C,130400,130000,邯郸市,
C,130500,130000,邢台市,
C,130600,130000,保定市,
C,130700,130000,张家口市,
C,130800,130000,承德市,
C,130900,130000,沧州市,
C,131000,130000,廊坊市,
C,131100,130000,衡水市,
C,140100,140000,太原市,
C,140200,140000,大同市,
C,140300,140000,阳泉市,
C,140400,140000,长治市,
C,140500,140000,晋城市,
C,140600,140000,朔州市,
C,140700,140000,晋中市,
C,140800,140000,运城市,
C,140900,140000,忻州市,
C,141000,140000,临汾市,
C,141100,140000,吕梁市,
C,150100,150000,呼和浩特市,
C,150200,150000,包头市,
C,150300,150000,乌海市,
C,150400,150000,赤峰市,
C,150500,150000,通辽市,
C,150600,150000,鄂尔多斯市,
C,150700,150000,呼伦贝尔市,
C,150800,150000,巴彦淖尔市,
C,150900,150000,乌兰察布市,
C,152200,150000,兴安盟,
C,152500,150000,锡林郭勒盟,
C,152900,150000,阿拉善盟,
C,210100,210000,沈阳市,
C,210200,210000,大连市,
C,210300,210000,鞍山市,
C,210400,210000,抚顺市,
C,210500,210000,本溪市,
C,210600,210000,丹东市,
C,210700,210000,锦州市,
C,210800,210000,营口市,
C,210900,210000,阜新市,
C,211000,210000,辽阳市,
C,211100,210000,盘锦市,
C,211200,210000,铁岭市,
C,211300,210000,朝阳市,
C,211400,210000,葫芦岛市,
C,220100,220000,长春市,
C,220200,220000,吉林市,
C,220300,220000,四平市,
C,220400,220000,辽源市,
C,220500,220000,通化市,
C,220600,220000,白山市,
C,220700,220000,松原市,
C,220800,220000,白城市,
C,222400,220000,延边朝鲜族自治州,
C,230100,230000,哈尔滨市,
C,230200,230000,齐齐哈尔市,
C,230300,230000,鸡西市,
C,230400,230000,鹤岗市,
C,230500,230000,双鸭山市,
C,230600,230000,大庆市,
C,230700,230000,伊春市,
C,230800,230000,佳木斯市,
C,230900,230000,七台河市,
C,231000,230000,牡丹江市,
C,231100,230000,黑河市,
C,231200,230000,绥化市,
C,232700,230000,大兴安岭地区,
C,310100,310000,上海市,上海
C,320100,320000,南京市,
C,320200,320000,无锡市,
C,320300,320000,徐州市,
C,320400,320000,常州市,
C,320500,320000,苏州市,
C,320600,320000,南通市,
C,320700,320000,连云港市,
C,320800,320000,淮安市,
C,320900,320000,盐城市,
C,321000,320000,扬州市,
C,321100,320000,镇江市,
C,321200,320000,泰州市,
C,321300,320000,宿迁市,
C,330100,330000,杭州市,
C,330200,330000,宁波市,
C,330300,330000,温州市,
C,330400,330000,嘉兴市,
C,330500,330000,湖州市,
C,330600,330000,绍兴市,
C,330700,330000,金华市,
C,330800,330000,衢州市,
C,330900,330000,舟山市,
C,331000,330000,台州市,
C,331100,330000,丽水市,
C,340100,340000,合肥市,
C,340200,340000,芜湖市,
C,340300,340000,蚌埠市,
C,340400,340000,淮南市,
C,340500,340000,马鞍山市,
C,340600,340000,淮北市,
C,340700,340000,铜陵市,
C,340800,340000,安庆市,
C,341000,340000,黄山市,
C,341100,340000,滁州市,
C,341200,340000,阜阳市,
C,341300,340000,宿州市,
C,341500,340000,六安市,
C,341600,340000,亳州市,
C,341700,340000,池州市,
C,341800,340000,宣城市,
C,350100,350000,福州市,
C,350200,350000,厦门市,
C,350300,350000,莆田市,
C,350400,350000,三明市,
C,350500,350000,泉州市,
C,350600,350000,漳州市,
C,350700,350000,南平市,
C,350800,350000,龙岩市,
C,350900,350000,宁德市,
C,360100,360000,南昌市,
C,360200,360000,景德镇市,
C,360300,360000,萍乡市,
C,360400,360000,九江市,
C,360500,360000,新余市,
C,360600,360000,鹰潭市,
C,360700,360000,赣州市,
C,360800,360000,吉安市,
C,360900,360000,宜春市,
C,361000,360000,抚州市,
C,361100,360000,上饶市,
C,370100,370000,济南市,
C,370200,370000,青岛市,
C,370300,370000,淄博市,
C,370400,370000,枣庄市,
C,370500,370000,东营市,
C,370600,370000,烟台市,
C,370700,370000,潍坊市,
C,370800,370000,济宁市,
C,370900,370000,泰安市,
C,371000,370000,威海市,
C,371100,370000,日照市,
C,371300,370000,临沂市,
C,371400,370000,德州市,
C,371500,370000,聊城市,
C,371600,370000,滨州市,
C,371700,370000,菏泽市,
C,410100,410000,郑州市,
C,410200,410000,开封市,
C,410300,410000,洛阳市,
C,410400,410000,平顶山市,
C,410500,410000,安阳市,
C,410600,410000,鹤壁市,
C,410700,410000,新乡市,
C,410800,410000,焦作市,
C,410900,410000,濮阳市,
C,411000,410000,许昌市,
C,411100,410000,漯河市,
C,411200,410000,三门峡市,
C,411300,410000,南阳市,
C,411400,410000,商丘市,
C,411500,410000,信阳市,
C,411600,410000,周口市,
C,411700,410000,驻马店市,
C,419001,410000,济源市,
C,420100,420000,武汉市,
C,420200,420000,黄石市,
C,420300,420000,十堰市,
C,420500,420000,宜昌市,
C,420600,420000,襄阳市,
C,420700,420000,鄂州市,
C,420800,420000,荆门市,
C,420900,420000,孝感市,
C,421000,420000,荆州市,
C,421100,420000,黄冈市,
C,421200,420000,咸宁市,
C,421300,420000,随州市,
C,422800,420000,恩施土家族苗族自治州,
C,429004,420000,仙桃市,
C,429005,420000,潜江市,
C,429006,420000,天门市,
C,429021,420000,神农架林区,
C,430100,430000,长沙市,
C,430200,430000,株洲市,
C,430300,430000,湘潭市,
C,430400,430000,衡阳市,
C,430500,430000,邵阳市,
C,430600,430000,岳阳市,
C,430700,430000,常德市,
C,430800,430000,张家界市,
C,430900,430000,益阳市,
C,431000,430000,郴州市,
C,431100,430000,永州市,
C,431200,430000,怀化市,
C,431300,430000,娄底市,
C,433100,430000,湘西土家族苗族自治州,
C,440100,440000,广州市,
C,440200,440000,韶关市,
C,440300,440000,深圳市,
C,440400,440000,珠海市,
C,440500,440000,汕头市,
C,440600,440000,佛山市,
C,440700,440000,江门市,
C,440800,440000,湛江市,
C,440900,440000,茂名市,
C,441200,440000,肇庆市,
C,441300,440000,惠州市,
C,441400,440000,梅州市,
C,441500,440000,汕尾市,
C,441600,440000,河源市,
C,441700,440000,阳江市,
C,441800,440000,清远市,
C,441900,440000,东莞市,
C,442000,440000,中山市,
C,445100,440000,潮州市,
C,445200,440000,揭阳市,
C,445300,440000,云浮市,
C,450100,450000,南宁市,
C,450200,450000,柳州市,
C,450300,450000,桂林市,
C,450400,450000,梧州市,
C,450500,450000,北海市,
C,450600,450000,防城港市,
C,450700,450000,钦州市,
C,450800,450000,贵港市,
C,450900,450000,玉林市,
C,451000,450000,百色市,
C,451100,450000,贺州市,
C,451200,450000,河池市,
C,451300,450000,来宾市,
C,451400,450000,崇左市,
C,460100,460000,海口市,
C,460200,460000,三亚市,
C,460300,460000,三沙市,
C,460400,460000,儋州市,
C,469001,460000,五指山市,
C,469002,460000,琼海市,
C,469005,460000,文昌市,
C,469006,460000,万宁市,
C,469007,460000,东方市,
C,469021,460000,定安县,
C,469022,460000,屯昌县,
C,469023,460000,澄迈县,
C,469024,460000,临高县,
C,469025,460000,白沙黎族自治县,
C,469026,460000,昌江黎族自治县,
C,469027,460000,乐东黎族自治县,
C,469028,460000,陵水黎族自治县,
C,469029,460000,保亭黎族苗族自治县,
C,469030,460000,琼中黎族苗族自治县,
C,500100,500000,重庆市,重庆
C,510100,510000,成都市,
C,510300,510000,自贡市,
C,510400,510000,攀枝花市,
C,510500,510000,泸州市,
C,510600,510000,德阳市,
C,510700,510000,绵阳市,
C,510800,510000,广元市,
C,510900,510000,遂宁市,
C,511000,510000,内江市,
C,511100,510000,乐山市,
C,511300,510000,南充市,
C,511400,510000,眉山市,
C,511500,510000,宜宾市,
C,511600,510000,广安市,
C,511700,510000,达州市,
C,511800,510000,雅安市,
C,511900,510000,巴中市,
C,512000,510000,资阳市,
C,513200,510000,阿坝藏族羌族自治州,
C,513300,510000,甘孜藏族自治州,
C,513400,510000,凉山彝族自治州,
C,520100,520000,贵阳市,
C,520200,520000,六盘水市,
C,520300,520000,遵义市,
C,520400,520000,安顺市,
C,520500,520000,毕节市,
C,520600,520000,铜仁市,
C,522300,520000,黔西南布依族苗族自治州,
C,522600,520000,黔东南苗族侗族自治州,
C,522700,520000,黔南布依族苗族自治州,
C,530100,530000,昆明市,
C,530300,530000,曲靖市,
C,530400,530000,玉溪市,
C,530500,530000,保山市,
C,530600,530000,昭通市,
C,530700,530000,丽江市,
C,530800,530000,普洱市,
C,530900,530000,临沧市,
C,532300,530000,楚雄彝族自治州,
C,532500,530000,红河哈尼族彝族自治州,
C,532600,530000,文山壮族苗族自治州,
C,532800,530000,西双版纳傣族自治州,
C,532900,530000,大理白族自治州,
C,533100,530000,德宏傣族景颇族自治州,
C,533300,530000,怒江傈僳族自治州,
C,533400,530000,迪庆藏族自治州,
C,540100,540000,拉萨市,
C,540200,540000,日喀则市,
C,540300,540000,昌都市,
C,540400,540000,林芝市,
C,540500,540000,山南市,
C,540600,540000,那曲市,
C,542500,540000,阿里地区,
C,610100,610000,西安市,
C,610200,610000,铜川市,
C,610300,610000,宝鸡市,
C,610400,610000,咸阳市,
C,610500,610000,渭南市,
C,610600,610000,延安市,
C,610700,610000,汉中市,
C,610800,610000,榆林市,
C,610900,610000,安康市,
C,611000,610000,商洛市,
C,620100,620000,兰州市,
C,620200,620000,嘉峪关市,
C,620300,620000,金昌市,
C,620400,620000,白银市,
C,620500,620000,天水市,
C,620600,620000,武威市,
C,620700,620000,张掖市,
C,620800,620000,平凉市,
C,620900,620000,酒泉市,
C,621000,620000,庆阳市,
C,621100,620000,定西市,
C,621200,620000,陇南市,
C,622900,620000,临夏回族自治州,
C,623000,620000,甘南藏族自治州,
C,630100,630000,西宁市,
C,630200,630000,海东市,
C,632200,630000,海北藏族自治州,
C,632300,630000,黄南藏族自治州,
C,632500,630000,海南藏族自治州,
C,632600,630000,果洛藏族自治州,
C,632700,630000,玉树藏族自治州,
C,632800,630000,海西蒙古族藏族自治州,
C,640100,640000,银川市,
C,640200,640000,石嘴山市,
C,640300,640000,吴忠市,
C,640400,640000,固原市,
C,640500,640000,中卫市,
C,650100,650000,乌鲁木齐市,
C,650200,650000,克拉玛依市,
C,650400,650000,吐鲁番市,
C,650500,650000,哈密市,
C,652300,650000,昌吉回族自治州,
C,652700,650000,博尔塔拉蒙古自治州,
C,652800,650000,巴音郭楞蒙古自治州,
C,652900,650000,阿克苏地区,
C,653000,650000,克孜勒苏柯尔克孜自治州,
C,653100,650000,喀什地区,
C,653200,650000,和田地区,
C,654000,650000,伊犁哈萨克自治州,
C,654200,650000,塔城地区,
C,654300,650000,阿勒泰地区,
C,659001,650000,石河子市,
C,659002,650000,阿拉尔市,
C,659003,650000,图木舒克市,
C,659004,650000,五家渠市,
C,659005,650000,北屯市,
C,659006,650000,铁门关市,
C,659007,650000,双河市,
C,659008,650000,可克达拉市,
C,659009,650000,昆玉市,
C,659010,650000,胡杨河市,
C,659011,650000,新星市,
C,659012,650000,白杨市,`

const PROVINCE_SUFFIXES = [
  '维吾尔自治区', '壮族自治区', '回族自治区', '特别行政区', '自治区', '省', '市',
]
const CITY_SUFFIXES = ['自治州', '地区', '盟', '市']
const SPECIAL_REGION_NAMES = new Set(['全国', '海外', '未知'])
const SIX_DIGITS = /^\d{6}$/

const provincesByCode = new Map()
const citiesByCode = new Map()
const provinceAliases = new Map()
const cityAliases = new Map()

const cleanText = value => String(value ?? '').normalize('NFKC').trim()
const aliasKey = value => cleanText(value).replace(/\s+/g, '').toLowerCase()

function stripSuffix(value, suffixes) {
  for (const suffix of suffixes) {
    if (value.endsWith(suffix) && value.length > suffix.length) {
      return value.slice(0, -suffix.length)
    }
  }
  return value
}

function addAlias(target, alias, region) {
  const key = aliasKey(alias)
  if (!key) return
  const matches = target.get(key) || []
  if (!matches.some(item => item.code === region.code)) matches.push(region)
  target.set(key, matches)
}

for (const line of REGION_CSV.split('\n')) {
  if (!line || line.startsWith('#') || line.startsWith('level,')) continue
  const [level, code, provinceCode, name, extraAliases = ''] = line.split(',')
  const region = Object.freeze({ level, code, provinceCode, name })
  const byCode = level === 'P' ? provincesByCode : citiesByCode
  const byAlias = level === 'P' ? provinceAliases : cityAliases
  byCode.set(code, region)
  const suffixes = level === 'P' ? PROVINCE_SUFFIXES : CITY_SUFFIXES
  const aliases = [name, stripSuffix(name, suffixes), ...extraAliases.split('|')]
  for (const alias of aliases) addAlias(byAlias, alias, region)
}

function normalizedCode(value, source) {
  const code = cleanText(value)
  return SIX_DIGITS.test(code) && source.has(code) ? code : ''
}

function uniqueAlias(source, value, provinceCode = '') {
  const matches = source.get(aliasKey(value)) || []
  const filtered = provinceCode
    ? matches.filter(region => region.provinceCode === provinceCode)
    : matches
  return filtered.length === 1 ? filtered[0] : null
}

export function isSpecialRegionName(value) {
  return SPECIAL_REGION_NAMES.has(cleanText(value))
}

export function normalizeProvinceCode(value) {
  return normalizedCode(value, provincesByCode)
}

export function normalizeCityCode(value, province = '') {
  const code = normalizedCode(value, citiesByCode)
  if (!code) return ''
  const provinceCode = normalizeProvinceCode(province) || provinceCodeForName(province)
  return !provinceCode || citiesByCode.get(code)?.provinceCode === provinceCode ? code : ''
}

export function provinceCodeForName(value) {
  const code = normalizeProvinceCode(value)
  if (code) return code
  if (isSpecialRegionName(value)) return ''
  return uniqueAlias(provinceAliases, value)?.code || ''
}

export function cityCodeForName(value, province = '') {
  const provinceCode = normalizeProvinceCode(province) || provinceCodeForName(province)
  const code = normalizeCityCode(value, provinceCode)
  if (code) return code
  return uniqueAlias(cityAliases, value, provinceCode)?.code || ''
}

export function provinceDisplayNameForCode(value) {
  const region = provincesByCode.get(normalizeProvinceCode(value))
  return region ? stripSuffix(region.name, PROVINCE_SUFFIXES) : ''
}

export function cityDisplayNameForCode(value) {
  const region = citiesByCode.get(normalizedCode(value, citiesByCode))
  return region ? stripSuffix(region.name, CITY_SUFFIXES) : ''
}

export function provinceCodeForOption(options, value) {
  const inputCode = provinceCodeForName(value)
  if (!inputCode) return ''
  return options.find(option => provinceCodeForName(option) === inputCode)
    ? inputCode : ''
}

export function provinceOptionForCode(options, value) {
  const code = normalizeProvinceCode(value)
  if (!code) return ''
  return options.find(option => provinceCodeForName(option) === code) || ''
}

export function cityOptionForCode(options, value, province = '') {
  const code = normalizeCityCode(value, province)
  if (!code) return ''
  return options.find(option => cityCodeForName(option, province) === code) || ''
}

/**
 * Resolve code fields without rewriting any display text.
 *
 * Codes are returned only when every displayed city can be paired with a valid
 * code. This matters for additive rollout: sending an empty or partial
 * cityCodes array alongside legacy names would make the new API reject an
 * otherwise valid legacy job.
 */
export function resolveJobRegionCodes(job = {}) {
  const workProvince = cleanText(job.workProvince)
  const workCities = Array.isArray(job.workCities)
    ? [...new Set(job.workCities.map(cleanText).filter(Boolean))]
    : cleanText(job.workCity)
      ? [...new Set(cleanText(job.workCity).split(/[,，、;；]/).map(cleanText).filter(Boolean))]
      : []

  if (isSpecialRegionName(workProvince)) {
    return { provinceCode: '', cityCodes: [] }
  }

  const namedProvinceCode = provinceCodeForName(workProvince)
  const suppliedProvinceCode = normalizeProvinceCode(job.provinceCode)
  const provinceCode = namedProvinceCode
    || (!workProvince ? suppliedProvinceCode : '')

  const suppliedCityCodes = Array.isArray(job.cityCodes)
    ? job.cityCodes.map(code => normalizeCityCode(code)).filter(Boolean)
    : []

  const cityCodes = workCities.map((city, index) => {
    const suppliedCode = suppliedCityCodes[index] || ''
    if (suppliedCode) {
      const suppliedRegion = citiesByCode.get(suppliedCode)
      const namedForSupplied = cityCodeForName(city, suppliedRegion?.provinceCode || '')
      if (namedForSupplied === suppliedCode
          && (!provinceCode || suppliedRegion?.provinceCode === provinceCode)) {
        return suppliedCode
      }
    }
    return cityCodeForName(city, provinceCode)
  })

  if (cityCodes.some(code => !code) || new Set(cityCodes).size !== cityCodes.length) {
    return { provinceCode, cityCodes: [] }
  }
  if (provinceCode && cityCodes.some(code => citiesByCode.get(code)?.provinceCode !== provinceCode)) {
    return { provinceCode, cityCodes: [] }
  }
  return { provinceCode, cityCodes }
}

export const REGION_CODE_SNAPSHOT = 'GB/T 2260 semantics · 2023-06-30'


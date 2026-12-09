import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Standalone JDK17-compatible DBA SQL generator. No DB access; no session/token creation. */
public final class AdminAiGrantBootstrap {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final String PERMISSIONS = "[\"admin.ai.use\",\"admin.job.content.write\",\"admin.job.read\",\"admin.analysis.job.read\",\"admin.analysis.application.read\",\"admin.analysis.favorite.read\",\"admin.job.publish.propose\",\"admin.job.unpublish.propose\",\"admin.job.publish.approve\",\"admin.job.unpublish.approve\",\"admin.change.read\",\"admin.job.import.publish\"]";
  private static final String SCOPE = "{\"type\":\"GLOBAL\"}";
  private static final String GRANT = "{\"permissions\":" + PERMISSIONS + ",\"scope\":" + SCOPE + "}";

  private record Target(long id, int role, long grantVersion) {}

  public static void main(String[] args) {
    try {
      run(args);
    } catch (Exception error) {
      // Never print exception messages containing private paths, environment values or plaintext.
      System.err.println("bootstrap generation failed: " + error.getClass().getSimpleName());
      System.exit(1);
    }
  }

  private static void run(String[] args) throws Exception {
    Map<String,String> options = new HashMap<>();
    for (int i=0; i<args.length; i+=2) {
      if (i+1 >= args.length || !Set.of("--candidates","--release-id","--operator","--reason","--output","--ledger").contains(args[i]) || options.put(args[i], args[i+1]) != null)
        throw new IllegalArgumentException();
    }
    if (options.size()!=6) throw new IllegalArgumentException();
    String release=options.get("--release-id"), operator=options.get("--operator"), reason=options.get("--reason");
    if (!release.matches("[A-Za-z0-9_.-]{1,128}") || operator.isBlank() || operator.length()>256 || reason.isBlank() || reason.length()>1000)
      throw new IllegalArgumentException();
    byte[] manifest=Files.readAllBytes(Path.of(options.get("--candidates")));
    String manifestSha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(manifest));
    List<Target> targets=new ArrayList<>(); Set<Long> ids=new HashSet<>();
    for (String line:new String(manifest,StandardCharsets.UTF_8).split("\\R")) {
      if (line.isBlank()) continue;
      String[] values=line.split("\\t",-1);
      if (values.length!=4) throw new IllegalArgumentException();
      long id=Long.parseLong(values[0]), version=Long.parseLong(values[3]);
      int role=Integer.parseInt(values[1]), status=Integer.parseInt(values[2]);
      if(id<=0 || !ids.add(id) || !Set.of(1,2).contains(role) || status!=1 || version<0) throw new IllegalArgumentException();
      targets.add(new Target(id,role,version));
    }
    if(targets.isEmpty()) throw new IllegalArgumentException();
    short keyVersion=Short.parseShort(System.getenv().getOrDefault("USER_CHANGE_KEY_VERSION","1"));
    if(keyVersion<=0) throw new IllegalArgumentException();
    Map<Short,SecretKeySpec> keys=new HashMap<>();
    String keyring=System.getenv().getOrDefault("USER_CHANGE_KEYS", "");
    if(!keyring.isBlank()) for(String pair:keyring.split(",")) {
      String[] parts=pair.trim().split("=",2);
      if(parts.length!=2) throw new IllegalArgumentException();
      short version=Short.parseShort(parts[0].trim());
      if(version<=0 || keys.containsKey(version)) throw new IllegalArgumentException();
      keys.put(version,decode(parts[1]));
    }
    String activeKey=System.getenv().getOrDefault("USER_CHANGE_KEY", "");
    if(!activeKey.isBlank()) keys.put(keyVersion,decode(activeKey));
    SecretKeySpec key=keys.get(keyVersion);
    if(key==null) throw new IllegalArgumentException();
    String generatedAt=Instant.now().toString();
    StringBuilder sql=new StringBuilder("-- Generated DBA deployment bootstrap. Run with mysql batch mode WITHOUT --force.\n");
    sql.append("-- Keep ALL writers paused. All grant/audit inserts are one transaction; no extra tables.\n");
    StringBuilder ledger=new StringBuilder("{\"status\":\"GENERATED_NOT_EXECUTED\",\"releaseId\":"+json(release)+",\"operator\":"+json(operator)+",\"authorizerType\":\"DBA_DEPLOYMENT\",\"actorId\":null,\"reason\":"+json(reason)+",\"manifestSha256\":"+json(manifestSha)+",\"generatedAt\":"+json(generatedAt)+",\"scope\":"+SCOPE+",\"permissions\":"+PERMISSIONS+",\"targets\":[");
    sql.append("START TRANSACTION;\n");
    sql.append("SELECT id FROM fc_user WHERE id IN (");
    sql.append(String.join(",",targets.stream().map(t->Long.toString(t.id())).toList()));
    sql.append(") ORDER BY id FOR UPDATE;\n");
    int missing=0;
    for(Target target:targets) {
      if(target.grantVersion()!=0) {
        if(ledger.charAt(ledger.length()-1)!='[') ledger.append(',');
        ledger.append("{\"userId\":").append(json(Long.toString(target.id()))).append(",\"action\":\"PRESERVE_EXISTING\",\"grantVersion\":").append(json(Long.toString(target.grantVersion()))).append('}');
        continue;
      }
      missing++;
      long eventId=RANDOM.nextLong() & Long.MAX_VALUE;
      if(eventId==0) eventId=1;
      String plaintext="{\"before\":{},\"after\":"+GRANT+",\"enabled\":true,\"validUntil\":null,\"deployment\":{\"releaseId\":"+json(release)+",\"operator\":"+json(operator)+",\"reason\":"+json(reason)+",\"authorizerType\":\"DBA_DEPLOYMENT\",\"candidateManifestSha256\":"+json(manifestSha)+",\"generatedAt\":"+json(generatedAt)+"}}";
      String aad="admin-ai:grant:"+target.id()+":1";
      byte[] plain=plaintext.getBytes(StandardCharsets.UTF_8);
      byte[] iv=new byte[12]; RANDOM.nextBytes(iv);
      Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,iv));
      cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
      byte[] encrypted=cipher.doFinal(plain);
      byte[] payload=ByteBuffer.allocate(iv.length+encrypted.length).put(iv).put(encrypted).array();
      // Self-check the actual ciphertext and AAD before producing any SQL.
      Cipher check=Cipher.getInstance("AES/GCM/NoPadding");
      check.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv)); check.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
      byte[] decoded=check.doFinal(encrypted);
      if(!MessageDigest.isEqual(plain,decoded)) throw new IllegalStateException();
      Arrays.fill(plain,(byte)0); Arrays.fill(decoded,(byte)0);
      String envelope="{\"keyVersion\":"+keyVersion+",\"payload\":\""+Base64.getEncoder().encodeToString(payload)+"\"}";
      sql.append("INSERT INTO fc_admin_permission_grant(user_id,grant_json,version,enabled,valid_until,updated_by) SELECT ").append(target.id()).append(',').append(hex(GRANT)).append(",1,1,NULL,NULL FROM fc_user u WHERE u.id=").append(target.id()).append(" AND u.role IN (1,2) AND u.status=1 AND NOT EXISTS(SELECT 1 FROM fc_admin_permission_grant g WHERE g.user_id=u.id);\n");
      sql.append("SET @admin_bootstrap_inserted=ROW_COUNT();\n");
      sql.append("INSERT INTO fc_admin_audit_event(id,actor_id,origin,resource_type,resource_id,from_version,to_version,event_type,snapshot_json) SELECT ").append(eventId).append(",NULL,'DEPLOYMENT','ADMIN_GRANT',").append(target.id()).append(",0,1,'GRANT_BOOTSTRAPPED',").append(hex(envelope)).append(" WHERE @admin_bootstrap_inserted=1;\n");
      sql.append("UPDATE fc_admin_ai_session SET epoch=epoch+1,active_run_id=NULL,lease_until=NULL WHERE operator_id=").append(target.id()).append(" AND @admin_bootstrap_inserted=1;\n");
      if(ledger.charAt(ledger.length()-1)!='[') ledger.append(',');
      ledger.append("{\"userId\":").append(json(Long.toString(target.id()))).append(",\"roleAtExport\":").append(target.role()).append(",\"action\":\"INSERT_IF_STILL_ELIGIBLE_AND_MISSING\",\"fromVersion\":\"0\",\"toVersion\":\"1\",\"auditEventId\":").append(json(Long.toString(eventId))).append('}');
    }
    sql.append("COMMIT;\n");
    sql.append("SELECT resource_id AS user_id,id AS audit_event_id,to_version FROM fc_admin_audit_event WHERE origin='DEPLOYMENT' AND event_type='GRANT_BOOTSTRAPPED' AND resource_type='ADMIN_GRANT' AND resource_id IN (");
    sql.append(String.join(",",targets.stream().map(t->Long.toString(t.id())).toList()));
    sql.append(") ORDER BY resource_id;\n");
    ledger.append("]}\n");
    Path output=Path.of(options.get("--output"));
    Files.createFile(output,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    Files.writeString(output,sql.toString(),StandardCharsets.UTF_8,StandardOpenOption.WRITE);
    Path ledgerPath=Path.of(options.get("--ledger"));
    Files.createFile(ledgerPath,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    Files.writeString(ledgerPath,ledger.toString(),StandardCharsets.UTF_8,StandardOpenOption.WRITE);
    System.out.println("bootstrap_sql_generated candidates="+targets.size()+" missing_in_manifest="+missing+" key_version="+keyVersion+" manifest_sha256="+manifestSha);
  }

  private static SecretKeySpec decode(String value) {
    byte[] bytes=Base64.getDecoder().decode(value.trim());
    if(bytes.length!=32) {Arrays.fill(bytes,(byte)0); throw new IllegalArgumentException();}
    SecretKeySpec key=new SecretKeySpec(bytes,"AES"); Arrays.fill(bytes,(byte)0); return key;
  }
  private static String hex(String value) {
    return "CONVERT(X'"+HexFormat.of().formatHex(value.getBytes(StandardCharsets.UTF_8))+"' USING utf8mb4)";
  }
  private static String json(String value) {
    StringBuilder out=new StringBuilder("\"");
    for(int i=0;i<value.length();i++) {
      char c=value.charAt(i);
      if(c=='\\' || c=='\"') out.append('\\').append(c);
      else if(c<0x20) out.append(String.format("\\u%04x",(int)c));
      else out.append(c);
    }
    return out.append('"').toString();
  }
}

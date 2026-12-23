import ai.opencode.feature.session.SecretFilter;
public class PrivacyTest {
 public static void main(String[] args) {
   String secret = "TestOnlyDummy123456789";
   for (String item:new String[]{"ghp_"+secret,"github_pat_"+secret,"sk-"+secret,"Bearer "+secret,"Authorization: Basic "+secret,
       "https://user:"+secret+"@example.invalid/","?token="+secret,"{\"api_key\":\""+secret+"\"}","GITHUB_TOKEN="+secret,"--password "+secret,"refresh_token="+secret,"cookie: "+secret,"Cookie: key=value; other="+secret,"Authorization: Custom "+secret,"X-Auth-Token: "+secret}) {
     if (SecretFilter.clean(item).contains(secret)) throw new AssertionError(item.substring(0,4));
   }
   SecretFilter.register(new String[] {secret,secret+"suffix"});
   if (SecretFilter.clean("arbitrary "+secret).contains(secret)) throw new AssertionError("registered value");
   if (SecretFilter.clean(secret+"suffix").contains("suffix")) throw new AssertionError();
   if (!"Build 42".equals(SecretFilter.clean("Build 42"))) throw new AssertionError();
   System.out.println("15 casos de credenciais simuladas e texto simples OK");
 }
}

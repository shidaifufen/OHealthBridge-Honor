package dev.ohealth.bridge.installer;

/** Limit the installer to an explicitly entered local-network device. */
public final class InstallTarget {
    public final String host; public final int port;
    private InstallTarget(String host,int port){this.host=host;this.port=port;}
    public static InstallTarget parse(String value){
        String[] parts=value.trim().split(":",-1);if(parts.length>2)throw new IllegalArgumentException("请填写手表的局域网 IPv4 地址:端口");
        String[] octets=parts[0].split("\\.",-1);if(octets.length!=4)throw new IllegalArgumentException("请填写手表的局域网 IPv4 地址");
        int[] n=new int[4];for(int i=0;i<4;i++){if(!octets[i].matches("0|[1-9][0-9]{0,2}"))throw new IllegalArgumentException("IP 地址格式不正确");n[i]=Integer.parseInt(octets[i]);if(n[i]>255)throw new IllegalArgumentException("IP 地址格式不正确");}
        if(!(n[0]==10||n[0]==192&&n[1]==168||n[0]==172&&n[1]>=16&&n[1]<=31)||n[3]==0||n[3]==255)throw new IllegalArgumentException("仅支持同一局域网内的手表地址");
        int port=5555;try{if(parts.length==2)port=Integer.parseInt(parts[1]);}catch(Exception e){throw new IllegalArgumentException("端口格式不正确");}
        if(port<1||port>65535)throw new IllegalArgumentException("端口需在 1–65535 之间");return new InstallTarget(parts[0],port);
    }
}

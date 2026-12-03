#include <libtorrent/session.hpp>
#include <libtorrent/settings_pack.hpp>
#include <libtorrent/load_torrent.hpp>
#include <libtorrent/torrent_handle.hpp>
#include <libtorrent/torrent_status.hpp>
#include <chrono>
#include <iostream>
#include <thread>
namespace lt=libtorrent;
int main(int argc,char**argv){
 if(argc!=3)return 1;
 lt::settings_pack s;s.set_str(lt::settings_pack::listen_interfaces,"127.0.0.1:0");
 s.set_bool(lt::settings_pack::enable_upnp,false);s.set_bool(lt::settings_pack::enable_natpmp,false);
 s.set_bool(lt::settings_pack::enable_dht,false);s.set_bool(lt::settings_pack::enable_lsd,false);
 lt::session ses(s);auto p=lt::load_torrent_file(argv[1]);p.save_path=argv[2];p.upload_limit=512*1024;
 p.flags&=~(lt::torrent_flags::paused|lt::torrent_flags::auto_managed);p.trackers.clear();p.flags|=lt::torrent_flags::override_trackers;
 auto h=ses.add_torrent(p);while(!h.status().is_seeding||ses.listen_port()==0)std::this_thread::sleep_for(std::chrono::milliseconds(100));
 std::cout<<ses.listen_port()<<std::endl;std::string line;std::getline(std::cin,line);
}
